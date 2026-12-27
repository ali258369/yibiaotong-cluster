package com.yibiaotong.cluster.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.yibiaotong.cluster.data.ble.BleLink
import com.yibiaotong.cluster.data.protocol.AntBmsProtocol
import com.yibiaotong.cluster.data.protocol.BmsStreamDemux
import com.yibiaotong.cluster.data.protocol.BmsCompat
import com.yibiaotong.cluster.data.protocol.LingboProtocol
import com.yibiaotong.cluster.data.settings.SettingsStore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 数据仓库：把「控制器 / BMS / GPS」三条来源收敛成一份 [Telemetry]。
 *
 * 约定：
 *  - 只有真正收到并校验通过的帧才写入字段；断线或超时的那一路，字段清回 null（界面显示 --）；
 *  - 不保存「上一次的值」，不做平滑、不做插值 —— 车机上看到的就是这一秒的真实读数；
 *  - 轮询节奏按实测：控制器 0x22 每 250ms 一问，BMS 0x01 每 1000ms 一问（设备只在被问时回一帧）。
 */
class TelemetryRepository(private val context: Context) {

    /**
     * 当日日出 / 日落（本地毫秒，Open-Meteo `daily=sunrise,sunset&timezone=auto` 的返回值）
     * 与 API 的 `current.is_day`（1 白天 / 0 夜）。没拿到就是 0 / null —— 界面据此区分清晨/白天/黄昏/夜间。
     */
    data class WxDay(val sunriseMs: Long = 0L, val sunsetMs: Long = 0L, val isDay: Int? = null)

    private val _wxDay = MutableStateFlow(WxDay())
    val wxDay: StateFlow<WxDay> = _wxDay.asStateFlow()

    companion object {
        /** 打开 APP 后自动连接的窗口：用户要求 60 秒 */
        const val BOOT_WINDOW_MS = 60_000L
        /** 手动点「连接」后的窗口：用户要求 30 秒 */
        const val MANUAL_CONNECT_WINDOW_MS = 30_000L
        /** 连上后多久一帧都没收到就认定「卡死」并重建连接：控制器 250ms 一问 → 12 秒；BMS 1s 一问 + 握手探测最多约 7 秒 → 15 秒 */
        private const val CTRL_STALE_MS = 12_000L
        private const val BMS_STALE_MS = 15_000L
        /** 两次「卡死重建」之间至少隔 30 秒（给重连 + 服务发现 + 握手留出时间） */
        private const val KICK_COOLDOWN_MS = 30_000L

        /**
         * BMS 广播名关键字（全小写，匹配用 contains）。
         * 出处：小O BMS 1.2.267 `Protocol.brandFromName` 的字符串常量表 ——
         * ANT / 蚂蚁、JBD / 嘉佰达、JK / 极空、DL / 达锂 DALY、YY / 彦阳 YANYANG、BW / 百维 BAIWEI、
         * TB / 拓邦 TOPBAND、AY、SP（嘉佰达 SP04S/SP05S 系列广播名）、以及通用 BMS / BATTERY 字样。
         */
        val BMS_NAME_HINTS = listOf(
            "ant", "蚂蚁", "jbd", "嘉佰达", "sp04", "sp05", "jk", "极空",
            "daly", "达锂", "yy", "彦阳", "bw", "百维", "tb", "拓邦",
            "ay", "bms", "battery", "smart"
        )
    }

    /**
     * 仓库自己的协程作用域。**必须带 CoroutineExceptionHandler**：
     * 默认情况下 SupervisorJob 里漏出的异常会交给线程的未捕获处理器 → 整个 App 闪退。
     * 这里统一记日志（并落进崩溃日志目录），让「某个后台协程出错」不至于把仪表打死。
     */
    private val crashHandler = CoroutineExceptionHandler { _, e ->
        android.util.Log.e("CLUSTER", "repo coroutine failed", e)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + crashHandler)

    /** 手动扫描时长：BLE 广播是概率性的，近距离板子也可能几秒才推一包，12 秒常漏 */
    private val SCAN_MS = 20_000L

    // 凌博控制器：二进制 AA55 帧只能走 FFF0（官方 App 的「数据口」），FFC0 是 AT 文本口，
    // 写错口控制器直接按非法命令拒收（1.0 MainActivity 反汇编结论 + 实车验证）。所以指定首选服务 FFF0。
    val controller = BleLink(context, "CTRL", emptyList(), null, preferredService = "FFF0")
    /**
     * BMS 不再按服务名白名单过滤（原 listOf("FFE1","FFF3","FFF5","FFE0") 是特征名，不是服务名）。
     * 现场日志（2026-12-22 16:01，嘉佰达 A5:C2:37:59:5A:21）：
     *   设备暴露的服务是 1800 / 1801 / 180A / FF00[FF01(NR), FF02(w,R)] / 00010203-…；
     *   白名单里没有 FF00，于是 FF00 被整段滤掉，只剩下的 00010203 被兜底选中 → 往一个没有 CCCD 的
     *   特征上写、收不到任何通知 → 5 秒后设备超时断开（status=8）。
     * 现在不过滤服务，交给 pickCharacteristics 按「同服务写/收配对、自定义服务优先」自动挑。
     */
    val bms = BleLink(context, "BMS", emptyList(), BMS_NAME_HINTS)

    /** 只用来「列设备」的扫描器：不做名字/服务过滤，看到什么都交给界面让用户挑 */
    private val scanner = BleLink(context, "SCAN", emptyList(), null)

    private val settings = SettingsStore(context)

    // ---------------- 码表时速来源（1.0 的「时速来源」两档）
    // 'hall' = 控制器 0x62 帧的转速 × 轮周长（车上是霍尔测速，经控制器上报）；
    // 'gps'  = 本机卫星实测。缺数据一律 --，绝不互相顶替。
    @Volatile private var spdSrc: String = settings.spdSrc
    @Volatile private var wheelMm: Int = settings.wheelMm
    /** 霍尔档里程积分的上一帧时间（控制器帧自带节奏，不依赖 GPS 有没有定位） */
    @Volatile private var lastHallAt = 0L
    /** 最后一次卫星定位的墙钟时间（看门狗据此判 GPS 是否陈旧，避免「已锁定」永远挂着） */
    @Volatile private var lastFixWall = 0L
    /** 长线能耗累计（1.0 energyTick）：只在车在走且功率有值时累计，每 15 秒结算一次 Wh/km */
    private var enWh = 0.0
    private var enKm = 0.0
    @Volatile private var whPerKm: Double? = null
    @Volatile private var lastEnergyT = 0L
    @Volatile private var lastLifeT = 0.0
    /** 10 分钟滚动样本（只记「车在走且有功率」的行驶段）：{t 秒, km, wh} */
    private data class EnSample(val t: Double, val km: Double, val wh: Double)
    private val enQ = ArrayDeque<EnSample>()
    /**
     * 曲线 47：汽车式续航/能耗的「保持值」。
     *  - effWkm：当前生效的能耗率（Wh/km），近期滚动 → 本次累计 → 上次沿用 → 瞬时兜底；停车后不清空；
     *  - heldRangeKm / heldWhKm / heldRemainAh：最后一次用真实数据算出来的结果，
     *    停车且持续收不到电压/电流/SOC 时继续显示它（汽车熄火后续航表不会变成 --）。
     */
    @Volatile private var effWkm: Double? = null

    // ---- 续航会话：BMS 连上开始、断开结束，只累计「行驶中」的能量与里程 ----
    // 主人要求：续航要按这条长线的平均功耗算，不要被瞬时值/几秒的电流带着乱跳。
    @Volatile private var sessOn = false
    @Volatile private var sessKm = 0.0
    @Volatile private var sessWh = 0.0
    /** 上一次会话结算出来的平均电耗（Wh/km），持久化，供新会话起步时兜底 */
    @Volatile private var sessWhKm: Double? = settings.lastSessWhKm.toDouble().takeIf { it > 2.0 }

    /** 轨迹会话的连接状态机：两条链路都在线 2 秒才开段，都断开 8 秒才收尾（防信号闪断把一段切成两截） */
    @Volatile private var linkUpAt = 0L
    @Volatile private var linkDownAt = 0L
    @Volatile private var lastBeatAt = 0L
    @Volatile private var heldRangeKm: Float? = null
    @Volatile private var heldWhKm: Float? = null
    @Volatile private var heldRemainAh: Float? = null

    /**
     * 改时速度来源 / 轮径，立刻按最近一次转速重算一遍（1.0 的 applyWheelMm 同样做法），
     * 免得界面上还挂着旧尺寸折算出来的速度。
     * 注意：切到 GPS 档时不能把上一帧「霍尔折算出来的车速」留在屏上当 GPS 读数，
     * 必须换成真实卫星车速；还没定位就清成 null（界面显示 --）。
     */
    fun setSpeedCfg(src: String, mm: Int) {
        spdSrc = if (src == "gps") "gps" else "hall"
        wheelMm = mm.coerceIn(400, 3000)
        lastHallAt = 0L      // 换档/换周长后重新起算，别把跨档的时间差一次补进里程
        val t = _state.value
        val hallSigned = signedHallKmh(t.rpm)
        _state.update {
            it.copy(
                speedFromHall = spdSrc == "hall",
                speedKmh = if (spdSrc == "hall") hallSpeedKmh(t.rpm)
                else (if (it.gpsReady) it.gpsSpeedKmh else null),
                hallKmhSigned = hallSigned
            )
        }
        refreshMood()
    }

    /** 带符号的折算车速（1.0 的 S.ctrlSpd）：负转速（倒转）给负值；超 120km/h 判不可信给 null */
    private fun signedHallKmh(rpm: Int?): Float? {
        if (rpm == null) return null
        val v = rpm / 60.0 * (wheelMm / 1000.0) * 3.6
        if (!v.isFinite() || kotlin.math.abs(v) > 120.0) return null
        return v.toFloat()
    }

    /**
     * 霍尔折算：v(km/h) = RPM ÷ 60 × 周长(m) × 3.6（1.0 真源 5421 行同一条式子）。
     * 转速是 s16，反转给负值：这里取量值，方向由状态字2的「倒车」标记，不当负速度。
     * 上限 120km/h（1.0 的 HALL_SPD_MAX）：电摩到不了，超过说明字段没解对，给 --。
     */
    private fun hallSpeedKmh(rpm: Int?): Float? {
        if (rpm == null) return null
        val v = kotlin.math.abs(rpm) / 60.0 * (wheelMm / 1000.0) * 3.6
        if (!v.isFinite() || v > 120.0) return null
        return v.toFloat()
    }

    /** 急加速原料：1 秒内涨 ≥10km/h，成立后保持 1.2s（只认真实车速，GPS/霍尔都算）。
     * 两个线程都会调：蓝牙线程（控制器帧，IO 协程）和主线程（定位回调）。ArrayDeque 不是线程安全的，
     * 不锁的话并发 addLast/removeFirst 会把内部数组搞乱（IndexOutOfBounds / 数据错乱），必须同步。 */
    private val spdLock = Any()
    private fun noteForAccel(t: Long, v: Float) {
        synchronized(spdLock) {
            spdHist.addLast(t to v)
            while (spdHist.isNotEmpty() && t - spdHist.first().first > 1600) spdHist.removeFirst()
            val ref = spdHist.firstOrNull { t - it.first <= 1000 }?.second
            if (ref != null && v - ref >= 10f) boostUntil = t + 1200
        }
    }

    // ---------------- 轨迹：自动/手动记录 + 落盘
    private val trackStore = com.yibiaotong.cluster.data.track.TrackStore(context)
    private val recorder = com.yibiaotong.cluster.data.track.TrackRecorder(trackStore).apply {
        autoEnabled = settings.autoRecord
    }
    /** 记录器不是线程安全的：定位回调的落盘协程（IO）与界面按钮（主线程）都会碰它，统一在同一把锁里操作 */
    private val recLock = Any()
    private val _tracks = MutableStateFlow(trackStore.list())
    /** 历史行程（自动 + 手动，按开始时间倒序） */
    val tracks: StateFlow<List<com.yibiaotong.cluster.data.track.TrackMeta>> = _tracks.asStateFlow()
    private val _activeTrack = MutableStateFlow<com.yibiaotong.cluster.data.track.TrackMeta?>(null)
    /** 正在记录的那一段（实时累计），没记就是 null */
    val activeTrack: StateFlow<com.yibiaotong.cluster.data.track.TrackMeta?> = _activeTrack.asStateFlow()

    // ---------------- 压差记录（每日峰值，落盘 SharedPreferences「delta_history_v1」）
    private val deltaStore = com.yibiaotong.cluster.data.track.DeltaStore(context)
    private val _deltaDays = MutableStateFlow(deltaStore.list())
    /** 每天的压差峰值（按日期倒序，最多 60 天） */
    val deltaDays: StateFlow<List<com.yibiaotong.cluster.data.track.DeltaDay>> = _deltaDays.asStateFlow()

    fun startManualTrack() {
        synchronized(recLock) {
            recorder.startManual()
            _activeTrack.value = recorder.liveMeta
        }
    }

    fun stopTrack() {
        val list = synchronized(recLock) {
            recorder.stop()
            _activeTrack.value = null
            trackStore.list()
        }
        _tracks.value = list
    }

    fun deleteTrack(id: String) {
        synchronized(recLock) { trackStore.delete(id) }
        _tracks.value = trackStore.list()
    }

    fun loadTrackPoints(id: String): List<com.yibiaotong.cluster.data.track.TrackPoint> = trackStore.points(id)

    fun discardTrack() {
        val list = synchronized(recLock) {
            recorder.discard()
            _activeTrack.value = null
            trackStore.list()
        }
        _tracks.value = list
    }

    fun setAutoRecord(on: Boolean) {
        synchronized(recLock) { recorder.autoEnabled = on }
        settings.autoRecord = on
    }

    private fun feedRecorder(loc: Location, speedKmh: Float?) {
        val st = _state.value
        val pl = com.yibiaotong.cluster.data.track.TrackPoint(
            t = loc.time, lat = loc.latitude, lon = loc.longitude,
            speedKmh = speedKmh, voltV = st.voltV, ampA = st.ampA,
            // 轨迹里的功率只记电池口径（保护板总压 × 电流，放电正/回充负）；控制器兜底的 powerW 不写进来
            powerW = if (st.voltV != null && st.ampA != null) -(st.voltV * st.ampA) else null
        )
        val (finished, activeNow) = synchronized(recLock) {
            val fin = recorder.onFix(pl)
            fin to (if (recorder.isRecording) recorder.liveMeta else null)
        }
        _activeTrack.value = activeNow
        if (finished != null) _tracks.value = trackStore.list()
    }

    /** 扫描结果（地址/名字/RSSI/广播到的服务），UI 直接消费 */
    val discovered: SharedFlow<BleLink.Found> get() = scanner.discovered

    val ctrlAddr: String? get() = settings.ctrlAddr
    val bmsAddr: String? get() = settings.bmsAddr

    private var scanJob: kotlinx.coroutines.Job? = null

    /**
     * 开始扫描：先把两路连接让出来（见 BleLink.pauseForScan 的注释——设备在连接态就不广播了），
     * 扫完自动恢复；扫描时长给到 20 秒，广播是概率性的，12 秒常常漏掉近距离板子。
     */
    fun startScan() {
        controller.pauseForScan()
        bms.pauseForScan()
        scanner.startDiscovery(SCAN_MS)
        scanJob?.cancel()
        scanJob = scope.launch {
            delay(SCAN_MS)
            resumeAfterScan()
        }
    }

    fun stopScan() {
        scanner.stopDiscovery()
        scanJob?.cancel()
        scanJob = null
        resumeAfterScan()
    }

    private fun resumeAfterScan() {
        controller.resumeAfterScan()
        bms.resumeAfterScan()
    }

    /** 绑定控制器地址并立刻连（用户在选择区点的那台） */
    fun bindController(address: String) {
        settings.ctrlAddr = address
        controller.stopDiscovery()
        controller.connectByAddress(address)
    }

    fun bindBms(address: String) {
        settings.bmsAddr = address
        bms.stopDiscovery()
        bms.connectByAddress(address)
    }

    fun forgetController() {
        settings.ctrlAddr = null
        controller.close()
    }

    fun forgetBms() {
        settings.bmsAddr = null
        bms.close()
    }

    private val _state = MutableStateFlow(Telemetry())
    val state: StateFlow<Telemetry> = _state.asStateFlow()

    private val ctrlBuf = ByteArray(4096)
    private var ctrlLen = 0
    /**
     * BMS 字节流拆帧分发器：ANT / JBD / JK 三条流式协议各自独立认帧头、各自校验，
     * 互不抢缓冲（见 BmsStreamDemux 注释）。原来 alpha79 的 if/else 写法把蚂蚁 ANT 的
     * 攒包分支挤掉了，导致蚂蚁「连上但永远等不到数据」。
     */
    private val bmsDemux = BmsStreamDemux()

    @Volatile private var lastCtrlAt = 0L
    @Volatile private var lastBmsAt = 0L
    /** 本次 GATT 连上（服务发现成功）的墙钟时刻：看门狗判「连上了却一帧没有」的起点 */
    @Volatile private var ctrlLinkUpWall = 0L
    @Volatile private var bmsLinkUpWall = 0L
    /** 上次因「连上无帧」主动重建连接的时刻（冷却 30 秒，避免连着没数据时反复拆链） */
    @Volatile private var lastCtrlKickAt = 0L
    @Volatile private var lastBmsKickAt = 0L
    /** 蓝牙链路连上时设备报的名字（BleLink.State.Connected(name)）。只用于「连接中」这一档状态显示：
     *  链路在、还没收到帧 → ctrlName/bmsName 非空但 ctrlReady/bmsReady 为 false；
     *  收到帧才叫「已连接」。以前这两个字段从没被赋值过，所以「连接中」永远显示不出来。 */
    @Volatile private var ctrlLinkName: String? = null
    @Volatile private var bmsLinkName: String? = null

    private var gpsListener: android.location.LocationListener? = null
    private var lastFixAt = 0L
    private var lastLat: Double? = null
    private var lastLon: Double? = null

    /** 车速历史，只留最近 1.6 秒，用来判「急加速」 */
    private val spdHist = ArrayDeque<Pair<Long, Float>>()
    @Volatile private var boostUntil = 0L
    @Volatile private var wxAt = 0L

    // ---- 未来 2 小时的 15 分钟档（天气提醒用）：时间 / 降水 mm / 直射辐射 / is_day ----
    @Volatile private var wxMt = LongArray(0)
    @Volatile private var wxMp = DoubleArray(0)
    @Volatile private var wxMd = DoubleArray(0)
    @Volatile private var wxMi = IntArray(0)
    private val wxMinFmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)

    fun start() {
        // 安卓 9 及以下：外设要求配对时系统会弹 PIN 框（控制器没有密码）→ 先装好弹窗拦截/自动应答
        com.yibiaotong.cluster.data.ble.BlePairingGate.install(context)
        scope.launch { collectController() }
        scope.launch { collectBms() }
        scope.launch { pollController() }
        scope.launch { pollBms() }
        scope.launch { watchdog() }
        scope.launch { weatherLoop() }
        startGps()
        // 上次 App 被系统杀掉留下的「未收尾」行程：用已经落盘的点补记，补完直接刷进历史列表
        scope.launch {
            val fixed = runCatching { trackStore.repairOpen() }.getOrDefault(0)
            // alpha94：旧版本记的电耗符号反了（放电极性没翻）。用已落盘的点按电池口径重算一遍旧记录。
            val redone = runCatching { trackStore.recomputeEnergy() }.getOrDefault(0)
            if (redone > 0) android.util.Log.i("CLUSTER", "recomputeEnergy: 重算 $redone 段旧行程电耗")
            if (fixed > 0 || redone > 0) {
                _tracks.value = trackStore.list()
                android.util.Log.i("CLUSTER", "repairOpen: 补记 $fixed 段上次未收尾的行程")
            }
        }
    }

    /**
     * 续航会话边界：BMS 出帧（连通且 4 秒内有数据）→ 开一个会话，累计清零；
     * BMS 不再出帧 → 会话结束，结算平均电耗并持久化，供下次起步兜底。
     * 会话里只有 energyTick 累计的「行驶中 & >50W」样本，静止功耗一概不进账。
     */
    private fun syncEnergySession(bmsAlive: Boolean) {
        if (bmsAlive && !sessOn) {
            sessOn = true
            sessKm = 0.0
            sessWh = 0.0
        } else if (!bmsAlive && sessOn) {
            sessOn = false
            val r = if (sessKm >= 0.3 && sessWh > 0.0) sessWh / sessKm else 0.0
            if (r > 2.0 && r < 200.0) {
                sessWhKm = r
                settings.lastSessWhKm = r.toFloat()
            }
            sessKm = 0.0
            sessWh = 0.0
        }
    }

    /**
     * 轨迹会话边界（主人要求）：
     *  · 霍尔（控制器）+ BMS 两条链路都在线并稳定 2 秒 → 自动开一段；
     *  · 两条链路（GATT）都断开并持续 8 秒 → 落盘收尾；只断一条不算结束（轮换连接/信号抖动不该切段）。
     *  · 结束时空段（<30m）由 recorder.stop() 直接丢弃。
     */
    private fun syncTrackSession(ctrlAlive: Boolean, bmsAlive: Boolean, now: Long) {
        val bothUp = ctrlAlive && bmsAlive
        val bothDown = !controller.isConnected() && !bms.isConnected()
        if (bothUp) {
            linkDownAt = 0L
            if (linkUpAt == 0L) linkUpAt = now
            if (now - linkUpAt >= 2_000L) {
                val started = synchronized(recLock) {
                    if (!recorder.isRecording && recorder.autoEnabled) {
                        recorder.startAuto(now)
                        _activeTrack.value = recorder.liveMeta
                        true
                    } else false
                }
                if (started) android.util.Log.i("CLUSTER", "track: 霍尔+BMS 都在线，开始记录")
            }
        } else {
            linkUpAt = 0L
            if (bothDown) {
                if (linkDownAt == 0L) linkDownAt = now
                if (now - linkDownAt >= 8_000L) {
                    val list = synchronized(recLock) {
                        // 不在这里就 return：stop() 内部会判空段（<30m 直接删目录）并落盘
                        if (!recorder.isRecording) null else {
                            recorder.stop()
                            _activeTrack.value = null
                            trackStore.list()
                        }
                    }
                    if (list != null) {
                        _tracks.value = list
                        android.util.Log.i("CLUSTER", "track: 霍尔+BMS 都断开，已保存一段")
                    }
                }
            } else {
                linkDownAt = 0L
            }
        }
    }

    // ------------------------------------------------------------ 控制器

    private suspend fun collectController() {
      while (scope.isActive) {
        try {
        controller.inbound.collect { chunk ->
            synchronized(ctrlBuf) {
                if (ctrlLen + chunk.size > ctrlBuf.size) ctrlLen = 0
                chunk.copyInto(ctrlBuf, ctrlLen)
                ctrlLen += chunk.size
                val (frames, consumed) = LingboProtocol.parseStream(ctrlBuf, ctrlLen)
                if (consumed > 0) {
                    ctrlBuf.copyInto(ctrlBuf, 0, consumed, ctrlLen)
                    ctrlLen -= consumed
                }
                for (f in frames) {
                    if (f.cmd != 0x62) continue
                    val m = LingboProtocol.decodeFoc(f.payload) ?: continue
                    lastCtrlAt = System.currentTimeMillis()
                    // 1.0 MainActivity（1966~1974 行）：volt = round(rawVolt / voltDiv, 0.1)；a = rawAmp / ampDiv；
                    // power = round(volt × a)。系数来自设置（默认 100 / 50，实测 -17/50=-0.34A 与官方同屏一致）
                    val vd = settings.voltDivisor.toDouble().let { if (it > 0.0) it else 100.0 }
                    val ad = settings.ampDivisor.toDouble().let { if (it > 0.0) it else 50.0 }
                    val ampF = m.rawAmp?.let { it / ad }
                    val volt = m.rawVolt?.let { Math.round(it / vd * 10.0) / 10.0 }
                    val amp = ampF?.let { Math.round(it * 10.0) / 10.0 }
                    val ctrlPow = if (volt != null && ampF != null) Math.round(volt * ampF).toDouble() else null
                    val hallSpd = if (spdSrc == "hall") hallSpeedKmh(m.rpm) else null
                    val hallSigned = signedHallKmh(m.rpm)
                    val nowMs = System.currentTimeMillis()
                    if (spdSrc == "hall" && hallSpd != null) noteForAccel(nowMs, hallSpd)
                    // 霍尔档的本次里程在控制器帧上积分（1Hz 等 GPS 更新太粗，而且没定位就完全不涨）
                    val hallDt = if (lastHallAt == 0L) 0.0
                    else ((nowMs - lastHallAt) / 1000.0).coerceIn(0.0, 2.0)
                    lastHallAt = nowMs
                    val hallKm = if (spdSrc == "hall" && hallSpd != null && hallDt > 0.0)
                        hallSpd / 3.6 * hallDt / 1000.0 else 0.0
                    _state.update {
                        it.copy(
                            rpm = m.rpm,
                            speedFromHall = spdSrc == "hall",
                            speedKmh = if (spdSrc == "hall") hallSpd else it.speedKmh,
                            hallKmhSigned = hallSigned,
                            tripKm = it.tripKm + hallKm.toFloat(),
                            // 1.0：总电压/电流只认蚂蚁 BMS 的帧；控制器自报值单独存，仅用于「实时功率」兜底
                            ctrlVoltV = volt ?: it.ctrlVoltV,
                            ctrlAmpA = amp ?: it.ctrlAmpA,
                            ctrlPowW = ctrlPow ?: it.ctrlPowW,
                            ecuTempC = m.ecuTemp,
                            motorTempC = m.motorTemp,
                            faultBits = m.faultBits,
                            stateWord1 = m.stateWord1,
                            stateWord2 = m.stateWord2,
                            thrPct = m.thrPct,
                            ctrlFrames = it.ctrlFrames + 1,
                            lastError = null
                        ).let { st -> applyPower(st) }
                    }
                }
                refreshMood()
            }
        }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 解析/写入出问题就等半秒重来，绝不让异常冒到线程默认处理器（那会闪退）
            android.util.Log.e("CLUSTER", "collectController restart", e)
            delay(500)
        }
      }
    }

    private suspend fun pollController() {
        while (scope.isActive) {
            controller.state.collect { st ->
                if (st is BleLink.State.Connected) {
                    ctrlLinkName = st.name
                    ctrlLinkUpWall = System.currentTimeMillis()
                    while (scope.isActive && controller.isConnected()) {
                        controller.write(LingboProtocol.FOC_QUERY)
                        delay(250)
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ BMS

    private suspend fun collectBms() {
      while (scope.isActive) {
        try {
        bms.inbound.collect { chunk ->
            if (chunk.isEmpty()) return@collect
            val hits = synchronized(bmsDemux) { bmsDemux.feed(chunk) }
            for (h in hits) applyBmsSnapshot(h.snap)
        }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.e("CLUSTER", "collectBms restart", e)
            delay(500)
        }
      }
    }

    /**
     * 把一帧 BMS 数据落到状态里。
     * 分帧的协议（JBD 0x03 基础信息 / 0x04 单体；基准帧不带电流或单体）只更新本帧真的带了的字段，
     * 其余保留上一帧的值，避免两帧交替时界面来回闪 `--`。读不到的仍然不填（不猜）。
     */
    private fun applyBmsSnapshot(snap: AntBmsProtocol.Snapshot) {
        val nowMs = System.currentTimeMillis()
        lastBmsAt = nowMs
        _state.update { st ->
            st.copy(
                soc = if (snap.socPercent in 0..100) snap.socPercent else st.soc,
                cells = if (snap.cellsVolt.isNotEmpty()) snap.cellsVolt else st.cells,
                bmsTemps = if (snap.tempsC.isNotEmpty()) snap.tempsC else st.bmsTemps,
                diffMv = snap.diffMv ?: st.diffMv,
                chargeMos = snap.chargeMos ?: st.chargeMos,
                dischargeMos = snap.dischargeMos ?: st.dischargeMos,
                // 电压 <=1V 视为这一帧没带可信总压，保留上一帧，避免界面闪 0.0V
                voltV = if (snap.totalVolt > 1.0) snap.totalVolt else st.voltV,
                ampA = if (snap.hasCurrent) snap.currentAmp else st.ampA,
                chem = snap.chem ?: st.chem,
                soh = snap.sohPercent ?: st.soh,
                packTotalAh = snap.totalAh ?: st.packTotalAh,
                balState = if (snap.balState != null) snap.balState else st.balState,
                balanceBits = snap.balanceBits ?: st.balanceBits,
                cycles = snap.cycles ?: st.cycles,
                bmsProto = BmsCompat.label,
                bmsFrames = st.bmsFrames + 1
            ).let { t -> applyPower(t) }
        }
        // 压差记录（alpha88 起）：先落状态，再把「这一帧时刻」的完整工况随峰值一起记下 ——
        // 瞬时功率 / 电流 / 总压 / SOC / 车速 / 电池温度 / 单体数，全部取刚从这一帧算出的状态值（读数缺失就是 null，不补）。
        // 动态还是静态压差由 DeltaStore.isDynamic(瞬时功率) 判定：|功率| ≥ 50 W = 动态，否则静态。
        if (snap.cellsVolt.size >= 2) {
            val mx = snap.cellsVolt.max()
            val mn = snap.cellsVolt.min()
            val dMv = snap.diffMv ?: kotlin.math.round((mx - mn) * 1000.0).toInt()
            val mxMv = kotlin.math.round(mx * 1000.0).toInt()
            val mnMv = kotlin.math.round(mn * 1000.0).toInt()
            val mxI = snap.cellsVolt.indexOf(mx) + 1
            val mnI = snap.cellsVolt.indexOf(mn) + 1
            val cur = _state.value
            val temps = cur.bmsTemps
            if (deltaStore.record(
                    nowMs, dMv, mxI, mnI, mxMv, mnMv,
                    powerW = cur.powerW, ampA = cur.ampA, voltV = cur.voltV, soc = cur.soc,
                    speedKmh = cur.speedKmh, powerSrc = cur.powerSrc.ifEmpty { null },
                    cellCount = cur.cells.size.takeIf { it >= 2 },
                    tempMaxC = temps.maxOrNull(), tempMinC = temps.minOrNull()
                )
            ) {
                _deltaDays.value = deltaStore.list()
            }
        }
    }

    /** 按缓存的 15 分钟序列重算天气提醒；变了才更新状态（界面那行小字跟着换） */
    private fun refreshWxHint() {
        val t = wxMt
        if (t.size < 2) return
        val hint = runCatching {
            com.yibiaotong.cluster.data.weather.WxHint.of(
                System.currentTimeMillis(), t, wxMp, wxMd, wxMi
            )
        }.getOrNull()
        if (hint != _state.value.wxHint) _state.update { it.copy(wxHint = hint) }
    }

    /**
     * 轮询：协议没认出来之前按「ANTS → 嘉佰达两帧 → 极空 → 彦阳 → Modbus」轮试探，
     * 一旦某个协议返回了可用帧就锁到该协议的命令上（JBD 的 0x03/0x04 两帧交替发）。
     */
    private suspend fun pollBms() {
        bms.state.collect { st ->
            if (st is BleLink.State.Connected) {
                bmsLinkName = st.name
                bmsLinkUpWall = System.currentTimeMillis()
                BmsCompat.reset()
                synchronized(bmsDemux) { bmsDemux.reset() }
                // 连上先按「蚂蚁 → 嘉佰达 → 极空 → 彦阳 → Modbus」顺序轮试探一次：
                // 谁先回了一帧能通过校验的数据，就锁到谁的命令上，之后只发那一个品牌的轮询帧
                val antPoll = AntBmsProtocol.POLL_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val jkPoll = BmsCompat.jkCmd(0x96)
                // 极空官方流程：连上先发 0x97（设备信息）再周期性 0x96（实时数据/保活）
                val jkDev = BmsCompat.jkCmd(0x97)
                // 彦阳/弗铭：从机地址 1 的 0xA0 主数据帧请求（小O nextYyCmd 序列第一帧）
                val yyPoll = BmsCompat.yyCmd(1, 0xA0, 81)
                val mbPoll = BmsCompat.modbusCmd()
                val probeList = listOf(
                    antPoll,
                    BmsCompat.hex("DDA50300FFFD77"), BmsCompat.hex("DDA50400FFFC77"),
                    jkDev, jkPoll, yyPoll, mbPoll
                )
                var turn = 0
                while (scope.isActive && bms.isConnected()) {
                    val locked = BmsCompat.active
                    val frames = if (locked != BmsCompat.Kind.NONE) BmsCompat.pollFrames(locked) else probeList
                    val f = frames[turn % frames.size]
                    // 刚开完 CCCD/服务发现那一下 GATT 常忙，第一次写会被拒（日志里「写 FF02 wt=1 被拒」），
                    // 隔 150ms 原样重试一次就行，不等下一轮 1 秒
                    if (!bms.write(f)) { delay(150); bms.write(f) }
                    turn++
                    delay(1000)
                }
            }
        }
    }

    // ------------------------------------------------------------ 看门狗

    /** 3 秒没收到某一路的帧，就把那一路的字段清空，界面自动回到 --；
     * GPS 超过 12 秒没有新定位也按「未定位」处理（否则「已锁定」会一直挂着骗人） */
    private suspend fun watchdog() {
        while (scope.isActive) {
            delay(1000)
            val now = System.currentTimeMillis()
            val ctrlAlive = controller.isConnected() && now - lastCtrlAt < 3000
            val boost = now < boostUntil
            val bmsAlive = bms.isConnected() && now - lastBmsAt < 4000
            val gpsAlive = lastFixWall != 0L && now - lastFixWall < 12_000L
            // 卡死自愈：GATT 还挂着、但超过 N 秒一帧都没收到（界面就是「蓝牙已连上，等待数据…」）→ 主动重建连接。
            // 断线有 onConnectionStateChange 兜底，这种「连着却没数据」没有任何回调，以前只能干等。
            // 起点取「最后一次收帧」与「本次连上时刻」里较晚的那个：刚连上先给握手留时间。
            if (controller.isConnected() && !ctrlAlive) {
                val base = maxOf(lastCtrlAt, ctrlLinkUpWall)
                if (base > 0 && now - base > CTRL_STALE_MS && now - lastCtrlKickAt > KICK_COOLDOWN_MS) {
                    lastCtrlKickAt = now
                    controller.kickReconnect("已连接 ${(now - base) / 1000} 秒没收到控制器帧")
                }
            }
            if (bms.isConnected() && !bmsAlive) {
                val base = maxOf(lastBmsAt, bmsLinkUpWall)
                if (base > 0 && now - base > BMS_STALE_MS && now - lastBmsKickAt > KICK_COOLDOWN_MS) {
                    lastBmsKickAt = now
                    bms.kickReconnect("已连接 ${(now - base) / 1000} 秒没收到电池帧")
                }
            }
            energyTick(now)
            syncEnergySession(bmsAlive)
            syncTrackSession(ctrlAlive, bmsAlive, now)
            // 轨迹心跳：每 5 秒把累计写进 meta.json，进程被杀也能补记
            if (now - lastBeatAt >= 5_000L) {
                lastBeatAt = now
                synchronized(recLock) { runCatching { recorder.heartbeat(now) } }
            }
            _state.update {
                var t = it.copy(
                    boostActive = boost,
                    ctrlReady = ctrlAlive,
                    bmsReady = bmsAlive,
                    gpsReady = gpsAlive,
                    ctrlName = if (controller.isConnected()) ctrlLinkName else null,
                    bmsName = if (bms.isConnected()) bmsLinkName else null
                )
                if (!gpsAlive && (t.gpsSpeedKmh != null || (spdSrc == "gps" && t.speedKmh != null))) {
                    t = t.copy(
                        gpsReady = false,
                        gpsSpeedKmh = null,
                        speedKmh = if (spdSrc == "gps") null else t.speedKmh
                    )
                }
                if (!ctrlAlive) t = t.copy(
                    rpm = null, ecuTempC = null, motorTempC = null, faultBits = null,
                    stateWord1 = null, stateWord2 = null, thrPct = null, hallKmhSigned = null,
                    // 霍尔档的车速是控制器转速折算出来的，控制器断线就该变 --，不能留着旧值
                    speedKmh = if (spdSrc == "hall") null else t.speedKmh
                )
                if (!bmsAlive) t = t.copy(
                    soc = null, cells = emptyList(), bmsTemps = emptyList(), diffMv = null,
                    voltV = null, ampA = null, chem = null, soh = null, packTotalAh = null,
                    balState = null, balanceBits = null, cycles = null, bmsProto = null
                )
                if (!ctrlAlive) t = t.copy(ctrlVoltV = null, ctrlAmpA = null, ctrlPowW = null)
                t = applyPower(t)
                val (rah, rkm) = computeRange(t)
                // 真实数据算得出就刷新保持值并更新；算不出（停车熄火 / 断线 / 没 SOC）就继续显示最后一次的行驶结果
                if (rah != null) heldRemainAh = rah
                if (rkm != null) heldRangeKm = rkm
                effWkm?.let { heldWhKm = it.toFloat() }
                t = t.copy(
                    remainAh = rah ?: heldRemainAh,
                    rangeKm = rkm ?: heldRangeKm,
                    energyWhPerKm = effWkm?.toFloat() ?: heldWhKm
                )
                t
            }
            refreshMood()
        }
    }

    /**
     * 长线能耗，逐条照 1.0 的 energyTick（真源 10443~10482 行）：
     *  - 只在「车真在走（车速 >1km/h）且功率 >5W」时累计 ∫P·dt（Wh）与 ∫v·dt（km）；
     *  - 每 15 秒（或第一次攒够 0.1km）结算一次 能耗 = Wh ÷ km，只接受 2~200 Wh/km 的合理值；
     *  - 停车 / 没电流 / 没速度时不动它，界面继续显示上一次结算出来的数；算不出就是 --。
     * 注意这是内存累计（App 重开归零），不写盘。
     */
    /**
     * 剩余容量 + 剩余续航（曲线 47 · 汽车式）：
     *  · 剩余容量 = 额定容量（手填）× SOC ÷ 100，与 1.0 remainAh() 一致；
     *  · 能耗率（Wh/km）按「近期滚动 → 本次累计 → 上次沿用 → 瞬时兜底」取：
     *      ① 近期滚动：从最新行驶样本往回累计到 0.5km（只留 10 分钟内样本），不足 0.3km 不采信
     *         —— 像汽车行车电脑的「近期平均」，路况变了跟得上，又不会被单帧电流带得乱跳；
     *      ② 本次累计：enWh / enKm（只在车在走且功率 >5W 时累计，每 15s 结算一次）；
     *      ③ 上次沿用：effWkm（停车不清空）；
     *      ④ 瞬时 P ÷ v（功率 >30W、车速 >1km/h，回充不取）；
     *  · 续航 = (剩余容量 × 当前总压) ÷ 能耗率；
     *  · 这里只回报**用活数据算得出**的结果；算不出的部分由 watchdog 用保持值继续显示。
     */
    private fun recentWhKm(): Double? {
        var km = 0.0
        var wh = 0.0
        for (i in enQ.indices.reversed()) {
            km += enQ[i].km
            wh += enQ[i].wh
            if (km >= 0.5) break
        }
        if (km < 0.3 || wh <= 0.0) return null
        val r = wh / km
        return if (r > 2.0 && r < 200.0) r else null
    }

    private fun computeRange(t: Telemetry): Pair<Float?, Float?> {
        // 额定容量：设置里手填的优先；没填就用保护板 0x11 帧自报的额定容量（P+16），都没有就是 0 → 算不出显示 --
        val cap = settings.capAh.takeIf { it > 0.5f }?.toDouble() ?: (t.packTotalAh ?: 0.0)
        val soc = t.soc
        val hasB = t.bmsReady && t.cells.isNotEmpty()
        val v = if (hasB) t.voltV else t.ctrlVoltV
        val remainAh: Double? = if (cap > 0.5 && soc != null) cap * soc / 100.0 else null

        // 能耗率优先级（主人要的「长线平均」在最前面）：
        //   ① 本次 BMS 会话平均（连上 → 现在，只算行驶样本，≥0.3km 才采信）
        //   ② 上一次会话平均（持久化，刚连上还不满 0.3km 时用它兜底）
        //   ③ 本次累计 enWh/enKm（App 生命周期内的长线）
        //   ④ 瞬时 P ÷ v（只在完全没历史时兜底）
        val sessRate: Double? = if (sessKm >= 0.3 && sessWh > 0.0) {
            (sessWh / sessKm).takeIf { it > 2.0 && it < 200.0 }
        } else null
        val session = whPerKm?.takeIf { it > 2.0 && it < 200.0 }
        val regenNow = hasB && (t.ampA ?: 0.0) > 0.0
        val instant: Double? = if (!regenNow) {
            val p: Double? = when {
                hasB && t.voltV != null && t.ampA != null -> kotlin.math.abs(t.voltV * t.ampA)
                !hasB && t.ctrlVoltV != null && t.ctrlAmpA != null -> kotlin.math.abs(t.ctrlVoltV * t.ctrlAmpA)
                else -> null
            }
            val spd = t.speedKmh?.toDouble()
            if (p != null && p > 30.0 && spd != null && spd > 1.0) {
                (p / spd).takeIf { it > 2.0 && it < 200.0 }
            } else null
        } else null
        val rate = sessRate ?: sessWhKm?.takeIf { it > 2.0 && it < 200.0 } ?: session ?: effWkm ?: instant
        if (rate != null) effWkm = rate

        if (v == null || soc == null || soc == 0 || remainAh == null || rate == null) {
            return Pair(remainAh?.toFloat(), null)
        }
        return Pair(remainAh.toFloat(), (remainAh * v / rate).toFloat())
    }

    /**
     * 实时功率，逐条照 1.0 的 `powerNow()`（真源 5553~5572 行）：
     *  · 优先 BMS：U × I，1.0 的 disp = -U×I → **放电为正、回充为负**；
     *  · BMS 没帧才退回控制器自报 ctrlPow（方向原样透传，不翻转）；
     *  · 两边都没有 → null（界面画 --），绝不拿上一次的值撑着。
     */
    private fun applyPower(t: Telemetry): Telemetry {
        val v = t.voltV
        val i = t.ampA
        return if (v != null && i != null) {
            t.copy(powerW = -(v * i), powerSrc = "BMS")
        } else if (t.ctrlPowW != null) {
            t.copy(powerW = t.ctrlPowW, powerSrc = "CTRL")
        } else {
            t.copy(powerW = null, powerSrc = "")
        }
    }

    private fun energyTick(now: Long) {
        val dt = if (lastEnergyT == 0L) 0.0 else ((now - lastEnergyT) / 1000.0).coerceIn(0.0, 3.0)
        lastEnergyT = now
        if (dt <= 0.0) return
        val t = _state.value
        val v = t.speedKmh
        // 1.0 curPowerAbs：有 BMS（且单体已解出）用 BMS 的 U×I，否则用控制器的 U×I；量值取绝对值
        val hasB = t.bmsReady && t.cells.isNotEmpty()
        val p: Double? = when {
            hasB && t.voltV != null && t.ampA != null -> kotlin.math.abs(t.voltV * t.ampA)
            !hasB && t.ctrlVoltV != null && t.ctrlAmpA != null -> kotlin.math.abs(t.ctrlVoltV * t.ctrlAmpA)
            else -> null
        }
        // 门槛：车速 > 3km/h（在走）且功率 > 50W。
        // 主人明确「50 瓦以内的功耗不记录」—— 静止时的待机/防盗/仪表功耗不进平均，否则续航会被越算越低。
        if (v != null && v > 3f && p != null && p > 50.0) {
            val dkm = v * dt / 3600.0
            val dwh = p * dt / 3600.0
            enKm += dkm
            enWh += dwh
            sessKm += dkm
            sessWh += dwh
            val tt = now / 1000.0
            enQ.addLast(EnSample(tt, dkm, dwh))
            while (enQ.isNotEmpty() && enQ.first().t < tt - 600.0) enQ.removeFirst()
        }
        val kmAhead = enKm >= 0.1
        if (lastLifeT == 0.0 || now / 1000.0 - lastLifeT >= 15.0 || (whPerKm == null && kmAhead)) {
            lastLifeT = now / 1000.0
            if (kmAhead && enWh > 0.0) {
                val r = enWh / enKm
                if (r > 2.0 && r < 200.0) whPerKm = r
            }
        }
    }

    /**
     * 左右灯条状态机，逐条照 1.0 的 `updateAmbient`（车机仪表-九号版.html 5760~5810 行）：
     *   刹车 = 状态字1 bit2（3 秒陈旧保护）；
     *   定速 = 状态字1 bit1（同样 3 秒陈旧保护）；
     *   超速 = 车速 > 60（≥70 时闪烁周期缩到 1 秒）；
     *   急加速 = 1 秒内车速涨 ≥10km/h，成立后保持 1.2 秒；
     *   大油门 = 转把 ≥70% 且放电电流 ≥8A；
     *   行驶 = 车速 ≥1km/h；其余静止。
     * 优先级：刹车 > 定速 > 超速 > 急加速 > 大油门 > 行驶 > 静止。
     * 缺任何一个字段就按 1.0 的「缺数据一律回落」，不推断。
     */
    private fun refreshMood() {
        val t = _state.value
        val now = System.currentTimeMillis()
        val fresh = t.stateWord1 != null && now - lastCtrlAt <= 3000
        val s1 = if (fresh) t.stateWord1 else null
        val braking = s1 != null && ((s1 shr 2) and 1) == 1
        val cruiseNow = s1 != null && ((s1 shr 1) and 1) == 1
        val spd = t.speedKmh
        val hotNow = spd != null && spd > 60f
        val accNow = now < boostUntil
        val thr = t.thrPct
        // 1.0：有 BMS 就认 BMS 的带符号电流（放电为负），否则用控制器的绝对值
        val disA = when {
            t.bmsReady && t.ampA != null -> if (t.ampA < 0) -t.ampA else 0.0
            t.ctrlReady && t.ctrlAmpA != null -> kotlin.math.abs(t.ctrlAmpA)   // 控制器电流单独一个字段，别拿 BMS 的冒充
            else -> null
        }
        val boostNow = thr != null && thr >= 70 && disA != null && disA >= 8.0
        val mood = when {
            braking -> VbMood.BRAKE
            cruiseNow -> VbMood.CRUISE
            hotNow -> VbMood.HOT
            accNow -> VbMood.ACC
            boostNow -> VbMood.BOOST
            spd != null && spd >= 1f -> VbMood.MOVE
            else -> VbMood.IDLE
        }
        val hotSec = if (spd != null && spd >= 70f) 1f else 2f
        _state.update { it.copy(vbMood = mood, hotSec = hotSec, boostActive = accNow) }
    }

    // ------------------------------------------------------------ GPS

    /** 定位权限是否已授予（界面用来显示真实状态） */
    fun gpsPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** 系统「定位」总开关是否打开 */
    fun gpsProviderEnabled(): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return try { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) } catch (_: Exception) { false }
    }

    /**
     * 拿到权限后**必须再调一次**：证明权限是在界面弹窗之后才到的，
     * 原来只在 start() 里调一次，权限还没授予就被 return 掉了，GPS 永远不启动。
     */
    fun ensureGps() = startGps()

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (gpsListener != null) return          // 已经在跑，别重复注册
        val granted = gpsPermissionGranted()
        if (!granted) return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        if (!lm.allProviders.contains(LocationManager.GPS_PROVIDER)) return
        val listener = object : android.location.LocationListener {
            override fun onLocationChanged(loc: Location) {
              // 这个回调跑在主线程 Looper 上：这里漏一个异常就是整个 App 闪退，所以整段兜底
              try {
                val speed = if (loc.hasSpeed()) loc.speed * 3.6f else null
                // 里程积分：用两次定位的时间差（秒）× 速度(m/s) → 米 → 公里；dt 封顶 5s 防止隧道后一次性补跳
                val t = loc.time
                val dt = if (lastFixAt == 0L) 0.0 else ((t - lastFixAt) / 1000.0).coerceIn(0.0, 5.0)
                lastFixAt = t
                lastFixWall = System.currentTimeMillis()
                // 里程积分跟着「时速来源」走：霍尔档用折算车速，GPS 档用卫星速度（1.0 10359 行同样的口径）
                val dKm = if (spdSrc == "gps" && speed != null && dt > 0.0)
                    speed.toDouble() / 3.6 * dt / 1000.0 else 0.0
                lastLat = loc.latitude
                lastLon = loc.longitude
                // 急加速只在 GPS 档吃卫星速度；霍尔档在控制器帧里吃折算值（见 0x62 处理）
                if (speed != null && spdSrc == "gps") noteForAccel(t, speed)
                _state.update {
                    it.copy(
                        gpsReady = true,
                        speedFromHall = spdSrc == "hall",
                        speedKmh = if (spdSrc == "gps") (speed ?: it.speedKmh) else it.speedKmh,
                        gpsSpeedKmh = speed ?: it.gpsSpeedKmh,
                        tripKm = it.tripKm + dKm.toFloat(),
                        lastLat = loc.latitude,
                        lastLon = loc.longitude
                    )
                }
                refreshMood()
                // 轨迹记录（有写文件，放到 IO 线程；判定与累计本身不重）
                scope.launch { runCatching { feedRecorder(loc, speed) } }
              } catch (e: Throwable) {
                android.util.Log.e("CLUSTER", "onLocationChanged failed", e)
              }
            }

            override fun onProviderDisabled(provider: String) {
                // 霍尔档的车速来自控制器，GPS 掉线不该把它一起清掉
                lastFixWall = 0L
                _state.update {
                    it.copy(
                        gpsReady = false,
                        gpsSpeedKmh = null,
                        speedKmh = if (spdSrc == "gps") null else it.speedKmh
                    )
                }
            }

            override fun onProviderEnabled(provider: String) {}

            @Deprecated("旧接口")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        gpsListener = listener
        // 先吃一次系统上次的已知位置：车机隔夜冷启动常常要好几分钟才拿到第一颗星，
        // 有上一次的 fix 就能立刻把天气（和起点）算出来——这是系统给的真实坐标，不是猜。
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            val last = try {
                lm.getLastKnownLocation(p)
            } catch (_: Exception) {
                null
            }
            if (last != null && Math.abs(System.currentTimeMillis() - last.time) < 24 * 3600_000L) {
                lastLat = last.latitude
                lastLon = last.longitude
                _state.update { it.copy(lastLat = last.latitude, lastLon = last.longitude) }
                break
            }
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper())
        } catch (_: Exception) {
        }
        // 1.0 的 chip 写的是「GPS 网络定位」：没有 GPS 星也能靠基站/Wi-Fi 给个位置把天气点亮
        try {
            if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2_000L, 0f, listener, Looper.getMainLooper())
            }
        } catch (_: Exception) {
        }
    }

    /** 有记住的地址就直连；没有才自动扫（车机上第一次用） */
    // ------------------------------------------------------------ 天气（Open-Meteo，无 key）

private suspend fun weatherLoop() {
        var lastFailAt = 0L
        while (scope.isActive) {
            // 首次拿到定位就立刻拉，不等一分钟；之后 10 分钟一次（Open-Meteo current 本身 15 分钟一档），
            // 失败则 3 分钟内不重试。
            delay(if (wxAt == 0L) 2_000 else 60_000)
            // 先按缓存的 15 分钟序列重算一次「X分后…」：分钟数每分钟跟着走，不用重新联网
            refreshWxHint()
            // 没有当前定位（车机冷启动常见「GPS 未定位」）就用上次拉天气用的坐标继续刷新，
            // 否则会一直挂着几小时前的旧天气（主人 2026-12-24：「上面明明有太阳，仪表写阴」就是这个）。
            val lat = lastLat ?: settings.lastWxLat.toDouble().takeIf { it != 0.0 } ?: continue
            val lon = lastLon ?: settings.lastWxLon.toDouble().takeIf { it != 0.0 } ?: continue
            if (wxAt != 0L && System.currentTimeMillis() - wxAt < 10 * 60 * 1000) continue
            if (lastFailAt != 0L && System.currentTimeMillis() - lastFailAt < 3 * 60 * 1000) continue
            try {
                // 源仍是 Open-Meteo（无 key、免注册），但模式指定中国气象局 GRAPES：
                // 默认 best_match（ECMWF/ICON）在华南薄云透光的天气里会报成「阴」，GRAPES 更贴本地实况。
                // 另外多要两个辐射量，用来核对「太阳到底照没照下来」（见 WxCode.refine）。
                fun buildUrl(withModel: Boolean) = java.net.URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=" + String.format(java.util.Locale.US, "%.3f", lat) +
                        "&longitude=" + String.format(java.util.Locale.US, "%.3f", lon) +
                        "&current=temperature_2m,weather_code,is_day,cloud_cover,direct_radiation,shortwave_radiation" +
                        (if (withModel) "&models=cma_grapes_global" else "") +
                        "&minutely_15=precipitation,direct_radiation,is_day&forecast_minutely_15=8" +
                        "&daily=sunrise,sunset&timezone=auto&forecast_days=1"
                )
                fun fetch(u: java.net.URL): String {
                    val conn = u.openConnection() as java.net.HttpURLConnection
                    return try {
                        conn.connectTimeout = 8000
                        conn.readTimeout = 8000
                        conn.inputStream.bufferedReader().use { it.readText() }
                    } finally {
                        conn.disconnect()
                    }
                }
                val body = try {
                    fetch(buildUrl(true))
                } catch (e: Exception) {
                    // GRAPES 模式偶发不可用（服务端 400/超时）：退回默认模式，天气不能因此整块空着
                    android.util.Log.w("CLUSTER", "cma_grapes_global 不可用，退回默认模式", e)
                    fetch(buildUrl(false))
                }
                val obj = org.json.JSONObject(body)
                val cur = obj.getJSONObject("current")
                val t = cur.optDouble("temperature_2m", Double.NaN)
                val rawCode = cur.optInt("weather_code", -1)
                val isDay = cur.optInt("is_day", -1).takeIf { it == 0 || it == 1 }
                val directW = cur.optDouble("direct_radiation", Double.NaN).takeIf { !it.isNaN() }
                val shortW = cur.optDouble("shortwave_radiation", Double.NaN).takeIf { !it.isNaN() }
                // 晴/阴按直射辐射订正（WxCode 的注释里写了为什么）：报「阴」但太阳照得下来 → 少云/晴
                val code = if (rawCode >= 0) com.yibiaotong.cluster.data.weather.WxCode.refine(rawCode, isDay, directW, shortW) else -1
                if (!t.isNaN() && code >= 0) {
                    wxAt = System.currentTimeMillis()
                    // 记下这次用的坐标：GPS 没定上位时下次还会用它接着刷新
                    settings.lastWxLat = lat.toFloat()
                    settings.lastWxLon = lon.toFloat()
                    // weatherLabel 是 Telemetry 的派生属性（weatherCode → 晴/多云…），这里只落订正后的值
                    _state.update { it.copy(weatherTempC = Math.round(t).toInt(), weatherCode = code) }
                }
                // 未来 2 小时（8 档 × 15 分钟）：降水 / 直射 / is_day，给「X分后雨停 / 下雨 / 出太阳」用
                try {
                    val mn = obj.optJSONObject("minutely_15")
                    val ta = mn?.optJSONArray("time")
                    val pa = mn?.optJSONArray("precipitation")
                    val da = mn?.optJSONArray("direct_radiation")
                    val ia = mn?.optJSONArray("is_day")
                    val cnt = minOf(ta?.length() ?: 0, pa?.length() ?: 0, da?.length() ?: 0, ia?.length() ?: 0)
                    if (cnt >= 2) {
                        val tt = LongArray(cnt); val pp = DoubleArray(cnt)
                        val dd = DoubleArray(cnt); val ii = IntArray(cnt)
                        for (k in 0 until cnt) {
                            tt[k] = wxMinFmt.parse(ta!!.optString(k))?.time ?: 0L
                            pp[k] = pa!!.optDouble(k, 0.0)
                            dd[k] = da!!.optDouble(k, 0.0)
                            ii[k] = ia!!.optInt(k, -1)
                        }
                        if (tt.isNotEmpty() && tt[0] > 0L) {
                            wxMt = tt; wxMp = pp; wxMd = dd; wxMi = ii
                        }
                    }
                } catch (_: Exception) {
                }
                // 日出 / 日落 / is_day：给天气特效分「清晨 / 白天 / 黄昏 / 夜间」，用来决定太阳位置、以及夜里画月亮而不是太阳。
                // 拿不到就保持 0/null，界面退回按本地钟点粗分档；绝不编造温度或天气。
                try {
                    val curIsDay = cur.optInt("is_day", -1).takeIf { it == 0 || it == 1 }
                    val daily = obj.optJSONObject("daily")
                    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)
                    val sr = daily?.optJSONArray("sunrise")?.optString(0)?.let { runCatching { fmt.parse(it)?.time }.getOrNull() } ?: 0L
                    val ss = daily?.optJSONArray("sunset")?.optString(0)?.let { runCatching { fmt.parse(it)?.time }.getOrNull() } ?: 0L
                    if (sr > 0 && ss > sr) _wxDay.value = WxDay(sr, ss, curIsDay)
                } catch (_: Exception) {
                }
            } catch (_: Exception) {
                // 拿不到就保持 --，不编造温度；3 分钟后再说
                lastFailAt = System.currentTimeMillis()
            }
        }
    }

    // ============================================================ 自动连接窗口
    //
    // 用户要求（第十二轮）：
    //  · 打开 APP 后 **60 秒**内持续自动搜索已绑定设备去连接；
    //  · 60 秒过了就不再自动连（不偷偷重连、不偷偷扫描）；
    //  · 用户点「连接」（手动）后，再给 **30 秒**持续搜索/重连。
    //
    // 实现分两层：BleLink 管「链路级」的退避重连（窗口内有时间上限、没有次数上限），
    // 这里管「业务级」的推进：有绑定地址就直连那台，没绑定就反复按名字/服务扫，
    // 每 10 秒兜底再推一次（扫描本身 12 秒就停，不续就会静默变成「什么都没在干」）。
    // 这一路真正出数据（3 秒内有帧）就提前收工，剩下的交给原来的断线重连逻辑。

    private val autoCtrlFlag = MutableStateFlow(false)
    private val autoBmsFlag = MutableStateFlow(false)

    /** 这一路是否正处在自动连接窗口（界面显示「正在自动搜索…」用） */
    val autoCtrlActive: StateFlow<Boolean> = autoCtrlFlag.asStateFlow()
    val autoBmsActive: StateFlow<Boolean> = autoBmsFlag.asStateFlow()

    private val winJobs = HashMap<String, kotlinx.coroutines.Job>()

    /** 打开 APP 时开窗：两路各 60 秒 */
    fun beginAutoConnect(windowMs: Long = 60_000L) {
        openWindow(true, windowMs)
        openWindow(false, windowMs)
    }

    private fun openWindow(ctrl: Boolean, windowMs: Long) {
        val key = if (ctrl) "ctrl" else "bms"
        val link = if (ctrl) controller else bms
        val addr = if (ctrl) settings.ctrlAddr else settings.bmsAddr
        val flag = if (ctrl) autoCtrlFlag else autoBmsFlag
        if (!link.hasPermission()) return          // 没权限：等权限回调里再开窗
        winJobs.remove(key)?.cancel()
        // 只开窗口（beginAutoConnect 不再自己 connect）。起始动作这里只做一次：
        // 有绑定地址直连那台；没绑定才按名字/服务扫（车机第一次用）。
        // 手上已经有 GATT（连接中/已连上正在出数据）就不动它 —— 以前每次 openWindow 都会掐掉重连，
        // 且 beginAutoConnect + connectByAddress 连续 connectGatt 两次（日志里两路各两次「MTU 协商结果」）。
        link.beginAutoConnect(windowMs)
        if (!link.hasLink()) {
            if (addr != null) link.connectByAddress(addr) else link.scan(12_000)
        }
        flag.value = true
        winJobs[key] = scope.launch {
            val until = SystemClock.elapsedRealtime() + windowMs
            var lastTryAt = SystemClock.elapsedRealtime()
            while (isActive && SystemClock.elapsedRealtime() < until) {
                delay(1_000)
                val fresh = link.isConnected() &&
                    System.currentTimeMillis() - (if (ctrl) lastCtrlAt else lastBmsAt) < 3_000
                if (fresh) break                       // 这路已经出数据，剩下交给断线重连
                if (SystemClock.elapsedRealtime() - lastTryAt >= 10_000) {
                    lastTryAt = SystemClock.elapsedRealtime()
                    // hasLink 而不是 isConnected：正在连接/正在发现服务（gatt != null、writeChar 还没选出来）
                    // 也算「在连」，不能再 connectByAddress 把它掐掉重开
                    if (!link.hasLink()) {
                        if (addr != null) link.connectByAddress(addr) else link.scan(12_000)
                    }
                }
            }
            val fresh = link.isConnected() &&
                System.currentTimeMillis() - (if (ctrl) lastCtrlAt else lastBmsAt) < 3_000
            // 收口：出数据了就保留重连；没出数据就彻底停手（不再偷偷连）
            link.endAutoConnect(fresh)
            flag.value = false
            winJobs.remove(key)
        }
    }

    /** 取消某一路的自动窗口（用户点「断开」/「解除绑定」时） */
    private fun cancelWindow(ctrl: Boolean) {
        val key = if (ctrl) "ctrl" else "bms"
        winJobs.remove(key)?.cancel()
        if (ctrl) autoCtrlFlag.value = false else autoBmsFlag.value = false
    }

    /** 只断开当前 GATT（保留绑定的地址）：下次点「连接」或下次开机还是直连这一台 */
    fun disconnectController() { cancelWindow(true); controller.close() }
    fun disconnectBms() { cancelWindow(false); bms.close() }

    /** 手动点「连接」：开 30 秒窗口，窗口内持续搜已绑定设备并重连 */
    fun connectController() = openWindow(true, MANUAL_CONNECT_WINDOW_MS)
    fun connectBms() = openWindow(false, MANUAL_CONNECT_WINDOW_MS)

    fun stop() {
        runCatching { if (recorder.isRecording) recorder.stop() }
        cancelWindow(true)
        cancelWindow(false)
        controller.close()
        bms.close()
        gpsListener?.let {
            try {
                (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
                    ?.removeUpdates(it)
            } catch (_: Exception) {
            }
        }
        gpsListener = null
        lastFixAt = 0L
    }
}
