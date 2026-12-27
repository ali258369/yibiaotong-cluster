package com.yibiaotong.cluster.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yibiaotong.cluster.data.Telemetry
import com.yibiaotong.cluster.data.TelemetryRepository
import com.yibiaotong.cluster.data.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 唯一的状态出口：UI 只读这里，不直接摸蓝牙。
 * 单向数据流：BleLink → Repository → ViewModel.state → Compose。
 */
class DashViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = TelemetryRepository(app)
    private val settings = SettingsStore(app)

    /**
     * 功能演示：合成数据只在这里替换出口，仓库（真实数据 / 轨迹记录 / 会话统计）一概不碰。
     * `_demoFrame` 只在开关打开时有值；关掉后 `telemetry` 立刻回到真实 `repo.state`。
     */
    private val _demoMode = MutableStateFlow(settings.demoMode)
    val demoMode: StateFlow<Boolean> = _demoMode.asStateFlow()

    private val _demoFrame = MutableStateFlow<com.yibiaotong.cluster.data.Telemetry?>(null)

    private var demoStartMs = 0L

    val telemetry: StateFlow<Telemetry> =
        kotlinx.coroutines.flow.combine(_demoMode, repo.state, _demoFrame) { on, real, fake ->
            if (on) fake ?: com.yibiaotong.cluster.data.DemoTelemetry.frame(0f) else real
        }.stateIn(viewModelScope, SharingStarted.Eagerly, Telemetry())

    fun setDemoMode(v: Boolean) {
        if (_demoMode.value == v) return
        _demoMode.value = v
        settings.demoMode = v
        if (v) {
            demoStartMs = System.currentTimeMillis()
            _demoFrame.value = com.yibiaotong.cluster.data.DemoTelemetry.frame(0f)
            showToast("功能演示已开：读数是演示数据，不写历史 · 设置里可关", 6_000L)
        } else {
            _demoFrame.value = null
            showToast("功能演示已关：回到真实设备数据", 4_000L)
        }
    }

    private val _uiScale = MutableStateFlow(settings.uiScale)
    val uiScale: StateFlow<Float> = _uiScale.asStateFlow()

    /** 整个 App 的四套外边距：横屏/竖屏各一套，各管各的屏幕；同轴两值永远相等 */
    private val _insetXLand = MutableStateFlow(settings.insetXLand)
    val insetXLand: StateFlow<Float> = _insetXLand.asStateFlow()
    private val _insetYLand = MutableStateFlow(settings.insetYLand)
    val insetYLand: StateFlow<Float> = _insetYLand.asStateFlow()
    private val _insetXPort = MutableStateFlow(settings.insetXPort)
    val insetXPort: StateFlow<Float> = _insetXPort.asStateFlow()
    private val _insetYPort = MutableStateFlow(settings.insetYPort)
    val insetYPort: StateFlow<Float> = _insetYPort.asStateFlow()
    /** 左右分开的四套边距（横屏左/右、竖屏左/右） */
    private val _insetLeftLand = MutableStateFlow(settings.insetLeftLand)
    val insetLeftLand: StateFlow<Float> = _insetLeftLand.asStateFlow()
    private val _insetRightLand = MutableStateFlow(settings.insetRightLand)
    val insetRightLand: StateFlow<Float> = _insetRightLand.asStateFlow()
    private val _insetLeftPort = MutableStateFlow(settings.insetLeftPort)
    val insetLeftPort: StateFlow<Float> = _insetLeftPort.asStateFlow()
    private val _insetRightPort = MutableStateFlow(settings.insetRightPort)
    val insetRightPort: StateFlow<Float> = _insetRightPort.asStateFlow()

    /** 是否把系统挖孔算进边距（默认关） */
    private val _respectCutout = MutableStateFlow(settings.respectCutout)
    val respectCutout: StateFlow<Boolean> = _respectCutout.asStateFlow()

    fun setInsetXLand(v: Float) {
        _insetXLand.value = v.coerceIn(-40f, 40f); settings.insetXLand = _insetXLand.value
    }

    fun setInsetYLand(v: Float) {
        _insetYLand.value = v.coerceIn(-40f, 40f); settings.insetYLand = _insetYLand.value
    }

    fun setInsetXPort(v: Float) {
        _insetXPort.value = v.coerceIn(-40f, 40f); settings.insetXPort = _insetXPort.value
    }

    fun setInsetYPort(v: Float) {
        _insetYPort.value = v.coerceIn(-40f, 40f); settings.insetYPort = _insetYPort.value
    }

    fun setInsetLeftLand(v: Float) {
        _insetLeftLand.value = v.coerceIn(-40f, 40f); settings.insetLeftLand = _insetLeftLand.value
    }

    fun setInsetRightLand(v: Float) {
        _insetRightLand.value = v.coerceIn(-40f, 40f); settings.insetRightLand = _insetRightLand.value
    }

    fun setInsetLeftPort(v: Float) {
        _insetLeftPort.value = v.coerceIn(-40f, 40f); settings.insetLeftPort = _insetLeftPort.value
    }

    fun setInsetRightPort(v: Float) {
        _insetRightPort.value = v.coerceIn(-40f, 40f); settings.insetRightPort = _insetRightPort.value
    }

    fun setRespectCutout(v: Boolean) {
        _respectCutout.value = v
        settings.respectCutout = v
    }


    private val _found = MutableStateFlow<List<com.yibiaotong.cluster.data.ble.BleLink.Found>>(emptyList())
    /** 当前扫到的设备（按 RSSI 从强到弱） */
    val found: StateFlow<List<com.yibiaotong.cluster.data.ble.BleLink.Found>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _boundCtrl = MutableStateFlow<String?>(null)
    val boundCtrl: StateFlow<String?> = _boundCtrl.asStateFlow()
    private val _boundBms = MutableStateFlow<String?>(null)
    val boundBms: StateFlow<String?> = _boundBms.asStateFlow()

    /** 权限/定位开关状态：每次授予或被拒后 +1，界面据此重查真实状态 */
    private val _permVersion = MutableStateFlow(0)
    val permVersion: StateFlow<Int> = _permVersion.asStateFlow()

    /** 悬浮窗 · 后台自动（离开仪表自动浮出，1.0 的 hudAuto，默认开） */
    private val _hudAuto = MutableStateFlow(settings.hudAuto)
    val hudAuto: StateFlow<Boolean> = _hudAuto.asStateFlow()
    fun setHudAuto(v: Boolean) {
        _hudAuto.value = v
        settings.hudAuto = v
        if (!v) runCatching { com.yibiaotong.cluster.service.HudOverlay.stop(getApplication()) }
    }

    /** 实时天气特效开关（单独开关，默认开） */
    private val _weatherFx = MutableStateFlow(settings.weatherFx)
    val weatherFx: StateFlow<Boolean> = _weatherFx.asStateFlow()
    fun setWeatherFx(v: Boolean) {
        _weatherFx.value = v
        settings.weatherFx = v
    }

    /** 自动反色（默认开）：亮背景 → 深字白卡；暗背景 → 白字深卡 */
    private val _accFx = MutableStateFlow(settings.accFx.takeIf { it in AccFx.all } ?: AccFx.NOVA)
    val accFx: StateFlow<String> = _accFx.asStateFlow()
    fun setAccFx(v: String) {
        if (v !in AccFx.all) return
        _accFx.value = v
        settings.accFx = v
    }

    private val _accFxOn = MutableStateFlow(settings.accFxOn)
    val accFxOn: StateFlow<Boolean> = _accFxOn.asStateFlow()
    fun setAccFxOn(v: Boolean) {
        _accFxOn.value = v
        settings.accFxOn = v
    }

    /** 仪表皮肤：orig / magi */
    private val _dashSkin = MutableStateFlow(settings.dashSkin)
    val dashSkin: StateFlow<String> = _dashSkin.asStateFlow()
    fun setDashSkin(v: String) {
        val n = if (v == "magi") "magi" else "orig"
        _dashSkin.value = n
        settings.dashSkin = n
    }

    /** 主题模式：auto（白天亮色 / 夜间暗色）/ day（固定亮色）/ night（固定暗色） */
    private val _themeMode = MutableStateFlow(settings.themeMode)
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    fun setThemeMode(m: String) {
        val v = m.takeIf { it in setOf("auto", "day", "night") } ?: "auto"
        _themeMode.value = v
        settings.themeMode = v
    }

    // ---------------- 背景图（横屏 / 竖屏分开存）
    private val _bgLand = MutableStateFlow(settings.bgLand)
    val bgLand: kotlinx.coroutines.flow.StateFlow<String?> = _bgLand.asStateFlow()
    private val _bgPort = MutableStateFlow(settings.bgPort)
    val bgPort: kotlinx.coroutines.flow.StateFlow<String?> = _bgPort.asStateFlow()
    private val _bgDim = MutableStateFlow(settings.bgDim)
    val bgDim: kotlinx.coroutines.flow.StateFlow<Float> = _bgDim.asStateFlow()

    /** 歌词：MediaSession 读当前歌 + 三源 LRC。开启状态持久化，授权状态每次现查 */
    val lyrics = com.yibiaotong.cluster.data.lyrics.LyricsController(app)
    private val _lyricOn = MutableStateFlow(settings.lyricOn)
    val lyricOn: StateFlow<Boolean> = _lyricOn.asStateFlow()
    val lyric: StateFlow<com.yibiaotong.cluster.data.lyrics.LyricsController.State> get() = lyrics.state

    /** 音乐背景开关：关掉后放歌也不再拿专辑封面当整屏底图（卡片磨砂、反色一并回到壁纸逻辑） */
    private val _coverBg = MutableStateFlow(settings.coverBgOn)
    val coverBg: StateFlow<Boolean> = _coverBg.asStateFlow()
    fun setCoverBg(v: Boolean) {
        _coverBg.value = v
        settings.coverBgOn = v
    }

    /** 播放中的专辑封面 → 整屏背景（1.0 的 #coverBg：放歌就把仪表背景换成这首歌的封面），受开关控制 */
    val cover: StateFlow<androidx.compose.ui.graphics.ImageBitmap?> =
        kotlinx.coroutines.flow.combine(lyrics.state, _coverBg) { st, on -> if (on) st.art else null }
            .distinctUntilChanged()
            .map { b -> b?.asImageBitmap() }
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    init {
        lyrics.setEnabled(_lyricOn.value)
        lyrics.start(viewModelScope)
    }

    fun setLyricOn(v: Boolean) {
        _lyricOn.value = v
        settings.lyricOn = v
        lyrics.setEnabled(v)
    }

    fun refreshLyricPermission() = lyrics.refreshPermission()

    /** 码表时速来源 + 轮毂周长（1.0 的「时速来源」「轮毂尺寸」） */
    private val _spdSrc = MutableStateFlow(settings.spdSrc)
    val spdSrc: StateFlow<String> = _spdSrc.asStateFlow()
    private val _wheelMm = MutableStateFlow(settings.wheelMm)
    val wheelMm: StateFlow<Int> = _wheelMm.asStateFlow()

    fun setSpdSrc(v: String) {
        val c = if (v == "gps") "gps" else "hall"
        _spdSrc.value = c
        settings.spdSrc = c
        repo.setSpeedCfg(c, _wheelMm.value)
    }

    private val _capAh = MutableStateFlow(settings.capAh)
    val capAh: StateFlow<Float> = _capAh.asStateFlow()
    /** 电池额定容量（1.0 的 setUserCapAh：只存本机；0 = 清空） */
    fun setCapAh(v: Float) {
        val c = if (v > 0.5f && v <= 999f) v else 0f
        _capAh.value = c
        settings.capAh = c
    }

    fun setWheelMm(mm: Int) {
        val c = mm.coerceIn(400, 3000)
        _wheelMm.value = c
        settings.wheelMm = c
        repo.setSpeedCfg(_spdSrc.value, c)
    }

    private val _cardAlpha = MutableStateFlow(settings.cardAlpha)
    val cardAlpha: kotlinx.coroutines.flow.StateFlow<Float> = _cardAlpha.asStateFlow()
    private val _frost = MutableStateFlow(settings.frost)
    val frost: kotlinx.coroutines.flow.StateFlow<Float> = _frost.asStateFlow()

    fun setCardAlpha(v: Float) {
        // 下限按用户要求放开到 0%（0% = 卡片底完全透明，只剩描边与磨砂底图）
        val c = v.coerceIn(0f, 1f)
        _cardAlpha.value = c
        settings.cardAlpha = c
    }

    fun setFrost(v: Float) {
        val c = v.coerceIn(0f, 1f)
        _frost.value = c
        settings.frost = c
    }

    fun setBgDim(v: Float) {
        val c = v.coerceIn(0f, 0.92f)
        _bgDim.value = c
        settings.bgDim = c
    }

    /** 选好的图拷进应用私有目录（不依赖相册授权长期有效），再落盘路径 */
    fun setBackground(landscape: Boolean, uri: android.net.Uri) {
        val app = getApplication<android.app.Application>()
        viewModelScope.launch {
            val dst = java.io.File(app.filesDir, "bg/" + if (landscape) "land.img" else "port.img")
            val ok = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    dst.parentFile?.mkdirs()
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        dst.outputStream().use { output -> input.copyTo(output) }
                    } ?: return@runCatching false
                    dst.length() > 1024
                }.getOrDefault(false)
            }
            if (!ok) {
                showToast("这张图读不出来，换一张试试", 6_000L)
                return@launch
            }
            val p = dst.absolutePath
            if (landscape) {
                settings.bgLand = p; _bgLand.value = p
            } else {
                settings.bgPort = p; _bgPort.value = p
            }
            showToast(if (landscape) "横屏背景已设置" else "竖屏背景已设置")
        }
    }

    fun clearBackground(landscape: Boolean) {
        val app = getApplication<android.app.Application>()
        val f = java.io.File(app.filesDir, "bg/" + if (landscape) "land.img" else "port.img")
        runCatching { f.delete() }
        if (landscape) {
            settings.bgLand = null; _bgLand.value = null
        } else {
            settings.bgPort = null; _bgPort.value = null
        }
        showToast(if (landscape) "已清除横屏背景" else "已清除竖屏背景")
    }

    // ---------------- 历史 / 轨迹
    val tracks: kotlinx.coroutines.flow.StateFlow<List<com.yibiaotong.cluster.data.track.TrackMeta>> = repo.tracks
    val activeTrack: kotlinx.coroutines.flow.StateFlow<com.yibiaotong.cluster.data.track.TrackMeta?> = repo.activeTrack
    val deltaDays: kotlinx.coroutines.flow.StateFlow<List<com.yibiaotong.cluster.data.track.DeltaDay>> = repo.deltaDays
    private val _autoRecord = MutableStateFlow(settings.autoRecord)
    val autoRecord: kotlinx.coroutines.flow.StateFlow<Boolean> = _autoRecord.asStateFlow()

    fun setAutoRecord(on: Boolean) {
        _autoRecord.value = on
        repo.setAutoRecord(on)
        showToast(if (on) "已开启自动记录里程" else "已关闭自动记录里程")
    }

    fun startManualTrack() {
        repo.startManualTrack()
        showToast("开始记录，这一段是手动模式")
    }

    fun stopTrack() {
        repo.stopTrack()
        showToast("已结束并保存")
    }

    fun deleteTrack(id: String) = repo.deleteTrack(id)

    fun discardTrack() {
        repo.discardTrack()
        showToast("已重置本段轨迹（未保存）")
    }

    fun loadTrackPoints(id: String): List<com.yibiaotong.cluster.data.track.TrackPoint> = repo.loadTrackPoints(id)

    // toast 不再常驻：3.5 秒自动消失，同一条内容 12 秒内不重复弹
    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()
    private var toastJob: kotlinx.coroutines.Job? = null
    private var lastToastText: String? = null
    private var lastToastAt = 0L

    /** 给页面用的 toast（历史页等需要自己提示的地方） */
    fun showToastPublic(msg: String, ttlMs: Long = 3_500L) = showToast(msg, ttlMs)

    private fun showToast(msg: String, ttlMs: Long = 3_500L) {
        val now = System.currentTimeMillis()
        if (msg == lastToastText && now - lastToastAt < 12_000L) return
        lastToastText = msg
        lastToastAt = now
        _toast.value = msg
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            kotlinx.coroutines.delay(ttlMs)
            if (_toast.value == msg) _toast.value = null
        }
    }

    /** 上次闪退的横幅提示（首页顶部常驻，直到用户点掉） */
    data class CrashPrompt(val at: Long)
    private val _crashPrompt = MutableStateFlow<CrashPrompt?>(null)
    val crashPrompt: StateFlow<CrashPrompt?> = _crashPrompt.asStateFlow()
    fun dismissCrashPrompt() { _crashPrompt.value = null }

    init {
        repo.start()
        // 上一次是闪退进来的：顶部挂横幅 + toast 指路，别让用户以为日志没存
        val lastCrash = com.yibiaotong.cluster.core.crash.CrashLog.lastCrashAt(app)
        if (lastCrash > 0 && System.currentTimeMillis() - lastCrash < 6 * 3600_000L) {
            _crashPrompt.value = CrashPrompt(lastCrash)
            showToast("上次闪退了，日志已存：顶部横幅可一键分享", 8_000L)
        }
        _boundCtrl.value = repo.ctrlAddr
        _boundBms.value = repo.bmsAddr
        viewModelScope.launch {
            repo.discovered.collect { f ->
                _found.update { cur ->
                    // 【抖动根因】以前每次收到一包广播就 filterNot+f+按 RSSI 重排：
                    // 一台设备每秒会推好几包，RSSI 一变整个列表就重排一次，手指底下的行
                    // 一直在换位置，所以「根本点不中」。现在改成**原地替换、顺序永不动**，
                    // 新设备只往后追加；RSSI 仍然实时刷新，只是不再影响排序。
                    //
                    // 【中继器扫不出来的根因】去重键原来是「只按 MAC」。
                    // 中继器克隆了 BMS 的 MAC、但广播名不同：它的广播包一来就被当成同一台设备的
                    // 重复包原地覆盖掉，所以列表里永远只有一行、中继那一路从来不出现。
                    // 1.0 真源 b211 的去重键是「MAC + 广播名」，这里照抄。
                    val idx = cur.indexOfFirst {
                        it.address.equals(f.address, ignoreCase = true) &&
                            it.advName.equals(f.advName, ignoreCase = true)
                    }
                    when {
                        idx >= 0 -> cur.toMutableList().also { it[idx] = f }
                        cur.size >= 60 -> cur
                        else -> cur + f
                    }
                }
            }
        }
        viewModelScope.launch {
            repo.controller.state.collect { st ->
                if (_demoMode.value) return@collect   // 演示时不刷连接 toast，别遮住界面
                when (st) {
                    // 自动连接窗口里这些是「正常重试」，不弹（界面连接页已经写着「正在自动搜索…」）：
                    // 否则 60 秒窗口每 10 秒补一次扫描，会被「正在找…/没找到设备」刷屏，还挡仪表。
                    is com.yibiaotong.cluster.data.ble.BleLink.State.Scanning ->
                        if (!autoQuiet(true)) showToast("正在找控制器…")
                    // GATT 连上 / 发现服务成功 ≠ 有数据。这里只说「蓝牙已连上」，
                    // 「已连接」这句话留给真的收到控制器 0x62 帧那一刻（见下面 ctrlReady 上升沿）
                    is com.yibiaotong.cluster.data.ble.BleLink.State.Connected ->
                        if (System.currentTimeMillis() - lastCtrlLinkToast > 30_000) {
                            lastCtrlLinkToast = System.currentTimeMillis()
                            showToast("控制器蓝牙已连上，等待数据…")
                        }
                    is com.yibiaotong.cluster.data.ble.BleLink.State.Failed ->
                        if (!autoQuiet(true) || linkFatal(st.reason)) showToast(st.reason, 6_000L)
                    else -> {}
                }
            }
        }
        viewModelScope.launch {
            repo.bms.state.collect { st ->
                if (_demoMode.value) return@collect
                when (st) {
                    is com.yibiaotong.cluster.data.ble.BleLink.State.Scanning ->
                        if (!autoQuiet(false)) showToast("正在找电池保护板…")
                    is com.yibiaotong.cluster.data.ble.BleLink.State.Connected ->
                        if (System.currentTimeMillis() - lastBmsLinkToast > 30_000) {
                            lastBmsLinkToast = System.currentTimeMillis()
                            showToast("电池板蓝牙已连上，等待数据…")
                        }
                    is com.yibiaotong.cluster.data.ble.BleLink.State.Failed ->
                        if (!autoQuiet(false) || linkFatal(st.reason)) showToast(st.reason, 6_000L)
                    else -> {}
                }
            }
        }
        // 自动窗口收口提示：60 秒 / 30 秒都过完了还没拿到数据，明确告诉用户「要连得自己点」
        viewModelScope.launch {
            var wasCtrlAuto = false
            var wasBmsAuto = false
            launch {
                repo.autoCtrlActive.collect { on ->
                    if (wasCtrlAuto && !on && !repo.state.value.ctrlReady) {
                        showToast("控制器：自动搜索已结束，需要时到「连接」页点连接")
                    }
                    wasCtrlAuto = on
                }
            }
            launch {
                repo.autoBmsActive.collect { on ->
                    if (wasBmsAuto && !on && !repo.state.value.bmsReady) {
                        showToast("电池：自动搜索已结束，需要时到「连接」页点连接")
                    }
                    wasBmsAuto = on
                }
            }
        }
        // 「已连接」= 真的收到校验通过的帧（watchdog 的 ctrlReady / bmsReady 由 false 变 true 的那一刻）。
        // 与主界面「已连接」判定同一条：有帧才算，蓝牙连着但没回帧只显示「连接中」。
        viewModelScope.launch {
            var wasCtrl = false
            var wasBms = false
            repo.state.collect { t ->
                if (!_demoMode.value) {
                    if (t.ctrlReady && !wasCtrl) showToast("控制器已连接")
                    if (t.bmsReady && !wasBms) showToast("电池保护板已连接")
                }
                wasCtrl = t.ctrlReady
                wasBms = t.bmsReady
            }
        }
    }

    /** 本次会话统计（真实累计，不是编的）：只统计拿得到的样本 */
    data class Session(
        val startedAt: Long = System.currentTimeMillis(),
        val maxSpeedKmh: Float? = null,
        val speedSum: Double = 0.0,
        val speedSamples: Int = 0
    )

    private val _session = MutableStateFlow(Session())
    val session: StateFlow<Session> = _session.asStateFlow()

    init {
        viewModelScope.launch {
            repo.state.collect { t ->
                // 悬浮窗的数据源：只喂**真实遥测**（演示数据走 telemetry 出口，不进这里），悬浮窗自己不算任何东西
                com.yibiaotong.cluster.service.HudFeed.snapshot = t
                // 只统计「在走」的样本（>1km/h）：原来把等红灯、停车连控制器没连时的 0 全算进平均，
                // 均速被越拉越低。负值/异常值直接不采信。
                val v = t.speedKmh?.takeIf { it > 1f }
                if (v != null) {
                    _session.update { s ->
                        s.copy(
                            maxSpeedKmh = maxOf(s.maxSpeedKmh ?: v, v),
                            speedSum = s.speedSum + v,
                            speedSamples = s.speedSamples + 1
                        )
                    }
                }
            }
        }
    }

    init {
        // 演示数据的节拍：10Hz，和真实串口/BLE 的上报节奏同量级，动画不会一顿一顿
        demoStartMs = System.currentTimeMillis()
        viewModelScope.launch {
            while (true) {
                if (_demoMode.value) {
                    val el = (System.currentTimeMillis() - demoStartMs) / 1000f
                    _demoFrame.value = com.yibiaotong.cluster.data.DemoTelemetry.frame(el)
                }
                kotlinx.coroutines.delay(100)
            }
        }
    }

    init {
        // 悬浮窗明暗：跟仪表同一套昼夜判定（ThemeMode，白天亮色 / 夜间暗色），只读真实遥测 + 天气
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(repo.state, _themeMode, repo.wxDay) { tt, mode, d ->
                Triple(tt, mode, d)
            }.collect { (tt, mode, d) ->
                com.yibiaotong.cluster.service.HudFeed.light = com.yibiaotong.cluster.ui.theme.ThemeMode.wantLight(
                    mode, System.currentTimeMillis(), d.sunriseMs, d.sunsetMs, tt.weatherCode
                )
            }
        }
    }

    private var lastGranted: Boolean? = null
    private var autoConnected = false

    /** 运行时权限回调：授予了就立刻补启 GPS（这是原来漏掉的那一步） */
    fun onPermissionResult() {
        val granted = repo.gpsPermissionGranted()
        repo.ensureGps()
        _permVersion.update { it + 1 }
        if (lastGranted != granted) {
            lastGranted = granted
            showToast(when {
                !granted -> "定位权限未授予，测速与里程不可用"
                !repo.gpsProviderEnabled() -> "定位权限已授予，但系统定位开关没开"
                else -> "定位权限已授予，正在搜星"
            })
        }
        // 开机第一次拿到权限后开「自动连接窗口」：60 秒内持续搜已绑定设备去连，
        // 过了就停手（用户要求）；之后再点「连接」才给 30 秒。
        if (granted && !autoConnected) {
            autoConnected = true
            repo.beginAutoConnect(TelemetryRepository.BOOT_WINDOW_MS)
            showToast("开始自动连接：60 秒内持续搜索已绑定设备")
        }
    }

    fun gpsPermissionGranted(): Boolean = repo.gpsPermissionGranted()
    fun gpsProviderEnabled(): Boolean = repo.gpsProviderEnabled()

    fun setUiScale(v: Float) {
        _uiScale.value = v.coerceIn(0.75f, 1.5f)
        settings.uiScale = _uiScale.value
    }


    fun connectController() = repo.connectController()
    fun connectBms() = repo.connectBms()

    private var lastCtrlLinkToast = 0L
    private var lastBmsLinkToast = 0L

    /** 这一路是否正处在自动连接窗口：窗口内的「找设备 / 连不上」属于正常重试，不再弹 toast */
    private fun autoQuiet(ctrl: Boolean): Boolean =
        (if (ctrl) repo.autoCtrlActive else repo.autoBmsActive).value

    /** 这些原因是「硬错误」（权限、蓝牙没开），窗口内也要立刻告诉用户 */
    private fun linkFatal(reason: String): Boolean =
        reason.contains("权限") || reason.contains("蓝牙未开启") || reason.contains("没有蓝牙") ||
            reason.contains("扫描器")

    /** 这一路是否正处在自动连接窗口（60 秒 / 手动 30 秒），界面用来显示「正在自动搜索…」 */
    val autoCtrl = repo.autoCtrlActive
    val autoBms = repo.autoBmsActive

    /** 当日日出/日落（天气接口给的），天气特效用它区分清晨/白天/黄昏/夜间 */
    val wxDay = repo.wxDay

    /** 扫描计时器：每次 startScan 都要把上一次的取消掉。
     *  （原来谁也没取消：连点两下「开始扫描」会有两个计时器，先跑完的那个把仍在扫描的界面提前写成「没在扫」。） */
    private var scanJob: kotlinx.coroutines.Job? = null

    /** 开始扫描（清空旧列表） */
    fun startScan() {
        _found.value = emptyList()
        _scanning.value = true
        repo.startScan()
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            kotlinx.coroutines.delay(20_000)
            _scanning.value = false
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        repo.stopScan()
        _scanning.value = false
    }

    /** 清空扫到的列表（不动绑定、不停扫描） */
    fun clearScan() {
        _found.value = emptyList()
    }

    /** 只断开、不改绑定：连接卡上的「断开」按钮 */
    fun disconnectController() = repo.disconnectController()
    fun disconnectBms() = repo.disconnectBms()

    fun bindController(address: String) {
        repo.bindController(address)
        _boundCtrl.value = address
        showToast("控制器已绑定 $address")
    }

    fun bindBms(address: String) {
        repo.bindBms(address)
        _boundBms.value = address
        showToast("电池板已绑定 $address")
    }

    fun forgetController() {
        repo.forgetController()
        _boundCtrl.value = null
    }

    fun forgetBms() {
        repo.forgetBms()
        _boundBms.value = null
    }


    override fun onCleared() {
        repo.stop()
        super.onCleared()
    }
}
