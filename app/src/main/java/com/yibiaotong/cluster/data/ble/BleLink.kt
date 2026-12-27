package com.yibiaotong.cluster.data.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile

import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.UUID

/**
 * 一条 BLE 连接的封装（控制器一条、BMS 一条，各一个实例）。
 *
 * 职责边界很清楚：
 *  - 只负责「连上、找特征、开通知、按节奏写帧、把收到的字节吐出去」；
 *  - **不解析协议**（解析在 data.protocol 里，纯函数、可单测）；
 *  - 不碰 UI，收到的字节通过 [inbound] 流给上层。
 *
 * 安卓 9(28) ~ 14(34) 的差异都收在这里：
 *  - 扫描权限：≤30 用 BLUETOOTH_ADMIN + 定位权限，≥31 用 BLUETOOTH_SCAN/CONNECT；
 *  - 写特征：≥33 走 writeCharacteristic(char, value, writeType)，旧版本走 setValue 那套；
 *  - CCCD 描述符同样按版本分支写。
 */
class BleLink(
    private val context: Context,
    private val tag: String,
    /** 服务 UUID 过滤（按短 UUID 匹配，如 "FFF0"）；null 表示不挑服务 */
    private val serviceFilter: List<String>,
    /** 设备名关键字（小写包含匹配）；null 表示不挑名字 */
    private val nameFilter: List<String>?,
    /**
     * 首选服务（短 UUID，如凌博控制器的 "FFF0"）：写口必须落在该服务里。
     * 凌博的 FFC0 是 AT 文本控制口、FFF0 才是 AA55 二进制数据口，写错口控制器直接拒收。
     */
    private val preferredService: String? = null
) {
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    /** 除主收帧特征外，这条链路上其它能通知的特征也一并订阅（不同厂家把数据放在不同特征里，全开才不会漏） */
    private val extraNotify = mutableListOf<BluetoothGattCharacteristic>()

    /**
     * 本次连接实际选中的 GATT 通道，形如「服务 FF00 · 写 FF02 / 收 FF01」。
     * 排查用：嘉佰达/极空这类板子换了固件就可能换 UUID，界面照实显示，不猜。
     */
    var channelInfo: String = ""
        private set

    /** 收到的原始字节（未解析） */
    val inbound = MutableSharedFlow<ByteArray>(
        replay = 0, extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val state = MutableSharedFlow<State>(replay = 1, extraBufferCapacity = 8)
    sealed class State {
        object Idle : State()
        data class Scanning(val found: String?) : State()
        data class Connected(val name: String) : State()
        data class Failed(val reason: String) : State()
    }

    private val main = Handler(Looper.getMainLooper())
    private var scanning = false

    // ---------------- 断线自动重连（有上限 + 退避，避免断链后界面一直挂着 -- 不回来）
    /** 用户/上层是否还期望连着：connect() 置 true，close()/shutdown() 置 false */
    private var wantConnected = false
    /**
     * 自动连接窗口截止时刻（elapsedRealtime）；0 = 没有窗口，只按 [MAX_RECONNECT] 退避。
     * 由来：用户要求「打开 APP 后 60 秒内一直搜已绑定设备去连，过了就停手；
     * 点了手动连接再给 30 秒」。窗口期内重连不再有次数上限（只受时间约束、退避压到 6 秒），
     * 窗口一过就彻底停手，不再偷偷重连。
     */
    private var retryUntil = 0L
    private var lastDevice: BluetoothDevice? = null
    /** 扫描占用期间为 true：这期间不主动发起连接（见 [pauseForScan]） */
    @Volatile
    private var autoPaused = false
    /** 最近一次收到帧的时刻（elapsedRealtime），用来判断「这条链路是不是正在出数据」 */
    @Volatile
    private var lastRxAt = 0L
    /** 本次 GATT 连上的时刻（elapsedRealtime）：断开日志里写「连了多久、最后一次收帧多久前」 */
    @Volatile
    private var linkUpAt = 0L
    /**
     * 这次「连接意愿」里是否曾经真正连上过（服务发现成功才算）。
     * 用途：连上过的链路掉线后，10 次快重连都不成功 → 降级为每 60 秒慢试，直到连回来或被用户断开；
     * 从没连上过的（开 App 60 秒窗口 / 手动 30 秒窗口）仍按原有规矩「窗口过了就停手」，不偷连。
     */
    @Volatile
    private var everConnected = false
    private var reconnectAttempts = 0
    /** MTU 协商还没回 onMtuChanged：这期间先不 discoverServices（等回调或者下面的 800ms 兜底） */
    private var mtuPending = false
    private val mtuFallback = Runnable {
        val g = gatt
        if (g != null && mtuPending) {
            mtuPending = false
            try { g.discoverServices() } catch (_: Exception) {}
        }
    }
    private val reconnectTask = Runnable {
        val d = lastDevice
        if (wantConnected && d != null) {
            Log.i(tag, "auto reconnect attempt #$reconnectAttempts")
            connectGattTo(d)
        }
    }

    fun hasPermission(): Boolean {
        val need = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return need.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    @SuppressLint("MissingPermission")
    fun scan(timeoutMs: Long = 15_000) {
        val a = adapter ?: run { emit(State.Failed("此设备没有蓝牙")); return }
        if (!a.isEnabled) { emit(State.Failed("蓝牙未开启")); return }
        if (!hasPermission()) { emit(State.Failed("缺少蓝牙/定位权限")); return }
        if (scanning) return
        scanning = true
        emit(State.Scanning(null))
        val scanner = a.bluetoothLeScanner ?: run {
            scanning = false; emit(State.Failed("扫描器不可用")); return
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
              try {
                val dev = result.device ?: return
                val name = try { result.scanRecord?.deviceName ?: dev.name } catch (e: SecurityException) { null }
                val services = result.scanRecord?.serviceUuids?.mapNotNull { shortUuid(it.uuid) } ?: emptyList()
                val nameOk = nameFilter == null || nameFilter.any { (name ?: "").lowercase().contains(it) }
                val svcOk = serviceFilter.isEmpty() || services.any { it in serviceFilter }
                if (nameOk && svcOk) {
                    try { scanner.stopScan(this) } catch (_: Exception) {}
                    scanning = false
                    emit(State.Scanning(name ?: dev.address))
                    connect(dev)
                }
              } catch (e: Throwable) {
                Log.e(tag, "onScanResult failed", e)
              }
            }

            override fun onScanFailed(errorCode: Int) {
                try {
                    scanning = false
                    emit(State.Failed("扫描失败 code=$errorCode"))
                } catch (_: Throwable) {}
            }
        }
        scanner.startScan(null, settings, cb)
        main.postDelayed({
            if (scanning) {
                try { scanner.stopScan(cb) } catch (_: Exception) {}
                scanning = false
                emit(State.Failed("没找到设备（请确认已上电、未被别的手机占用）"))
            }
        }, timeoutMs)
    }

    // ---------------------------------------------------------------- 手动选设备（扫描区 / 选择区）

    /** 扫到的一台设备（原始信息，不做筛选、不做猜测） */
    data class Found(
        val address: String,
        val name: String?,
        val rssi: Int,
        val services: List<String>,
        val device: BluetoothDevice,
        /**
         * 广播包里的设备名（原样、已 trim，没有就是空串）。
         * 去重必须用「地址 + 它」：中继器（克隆 BMS 的 MAC、广播名不同）与原件同址不同名，
         * 1.0 真源 b211 就是靠这个把中继那一路单独列出来的（只按 MAC 去重会把中继整条丢掉）。
         */
        val advName: String = ""
    )

    /** 扫描结果流：只吐「看到什么」，连不连由用户决定 */
    val discovered = MutableSharedFlow<Found>(
        replay = 0, extraBufferCapacity = 96,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** 扫描日志去重（同一台设备会连推几十包，只记第一条） */
    private val logged = HashSet<String>()
    private var listScanCb: ScanCallback? = null
    private var listScanner: android.bluetooth.le.BluetoothLeScanner? = null

    /** 开始列设备列表（超时自动停，不自动连接） */
    @SuppressLint("MissingPermission")
    fun startDiscovery(timeoutMs: Long = 12_000) {
        val a = adapter ?: run { emit(State.Failed("此设备没有蓝牙")); return }
        if (!a.isEnabled) { emit(State.Failed("蓝牙未开启，请先打开蓝牙")); return }
        if (!hasPermission()) { emit(State.Failed("缺少蓝牙/定位权限")); return }
        stopDiscovery()
        logged.clear()
        BleLog.add(tag, "开始扫描（${timeoutMs / 1000} 秒）")
        val sc = a.bluetoothLeScanner ?: run { emit(State.Failed("扫描器不可用")); return }
        listScanner = sc
        emit(State.Scanning(null))
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
              try {
                val dev = result.device ?: return
                val advName = try { result.scanRecord?.deviceName?.trim().orEmpty() } catch (e: Throwable) { "" }
                val name = advName.ifEmpty { try { dev.name } catch (e: SecurityException) { null } }
                val svc = result.scanRecord?.serviceUuids?.mapNotNull { shortUuid(it.uuid) } ?: emptyList()
                val key = dev.address.uppercase() + "|" + advName
                if (logged.add(key)) {
                    BleLog.add(
                        tag,
                        "扫到 ${dev.address} 「${advName.ifEmpty { "无名" }}」 rssi=${result.rssi}" +
                            " 服务=" + (if (svc.isEmpty()) "无" else svc.joinToString("/"))
                    )
                }
                discovered.tryEmit(Found(dev.address, name, result.rssi, svc, dev, advName))
              } catch (e: Throwable) {
                Log.e(tag, "onScanResult(list) failed", e)
              }
            }

            override fun onScanFailed(errorCode: Int) {
                try { emit(State.Failed("扫描失败 code=$errorCode")) } catch (_: Throwable) {}
            }
        }
        listScanCb = cb
        sc.startScan(null, settings, cb)
        main.postDelayed({ if (listScanCb === cb) stopDiscovery() }, timeoutMs)
    }

    @SuppressLint("MissingPermission")
    fun stopDiscovery() {
        val cb = listScanCb ?: return
        listScanCb = null
        try { listScanner?.stopScan(cb) } catch (_: Exception) {}
    }

    /** 按 MAC 地址直连（用户在选择区点的那台） */
    @SuppressLint("MissingPermission")
    fun connectByAddress(address: String): Boolean {
        val a = adapter ?: run { emit(State.Failed("此设备没有蓝牙")); return false }
        return try {
            connect(a.getRemoteDevice(address))
            true
        } catch (e: Exception) {
            emit(State.Failed("地址无效：$address"))
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        // 用户/上层主动发起：记下目标设备，允许断线后自动重连，次数从头算
        rememberDevice(device)
        wantConnected = true
        reconnectAttempts = 0
        connectGattTo(device)
    }

    private fun rememberDevice(device: BluetoothDevice) {
        if (device.equals(lastDevice)) return
        // 换了设备：旧地址的重连任务作废
        main.removeCallbacks(reconnectTask)
        lastDevice = device
    }

    @SuppressLint("MissingPermission")
    private fun connectGattTo(device: BluetoothDevice) {
        lastDevice = device
        // 之前排下的「断线重连」任务必须作废：否则它到点还会再 connectGattTo 一次，
        // 把手上刚建好的连接关掉重开（同地址时 rememberDevice 直接 return，那条任务没人清）。
        main.removeCallbacks(reconnectTask)
        closeGatt()
        try {
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, callback)
            }
        } catch (e: SecurityException) {
            emit(State.Failed("连接被系统拒绝（权限）"))
        } catch (e: Exception) {
            emit(State.Failed("连接失败：${e.message}"))
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            BleLog.add(tag, "MTU 协商结果 $mtu（status=$status）")
            main.post {
                if (g === gatt && mtuPending) {
                    mtuPending = false
                    main.removeCallbacks(mtuFallback)
                    try { g.discoverServices() } catch (_: Exception) {}
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            try {
                // 旧连接（换设备 / 重连时被 closeGatt 掉的那条）迟到的回调必须丢掉：
                // 否则它会把「刚建好的新 gatt」当旧连接 close 掉，并再排一次重连 —— 连接来回抖
                if (g !== gatt) return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    linkUpAt = SystemClock.elapsedRealtime()
                    // 1.0 真机同款：先把连接优先级提上去、MTU 拉到 247。
                    // 2.0 以前从没申请过 MTU：BLE 默认 23 → 一次通知只有 20 字节，蚂蚁 178 字节的 0x11 帧、
                    // 极空 300 字节实时帧、凌博 0x62 帧全被拆成一串小包。
                    // requestMtu 是异步的：等 onMtuChanged 再 discoverServices，避免和「发现服务」两个 GATT
                    // 操作打架；800ms 没回调就走兜底直接发现，不让个别机型卡在协商上。
                    try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) } catch (_: Throwable) {}
                    val asked = try { g.requestMtu(247) } catch (_: Throwable) { false }
                    if (asked) {
                        BleLog.add(tag, "已连上 ${g.device.address}，先协商 MTU 再发现服务")
                        mtuPending = true
                        main.removeCallbacks(mtuFallback)
                        main.postDelayed(mtuFallback, 800)
                    } else {
                        BleLog.add(tag, "已连上 ${g.device.address}，开始发现服务（MTU 申请未受理，按默认 MTU）")
                        g.discoverServices()
                    }
                } else {
                    closeGatt()
                    // 只有在「还想连着」时才报错并重连；用户点解除 / 主动关闭时不弹「连接断开」
                    if (wantConnected) {
                        val nowRt = SystemClock.elapsedRealtime()
                        val alive = if (linkUpAt > 0L) "${(nowRt - linkUpAt) / 1000}s" else "?"
                        val rxAgo = if (lastRxAt > 0L) "${(nowRt - lastRxAt) / 1000}s" else "?"
                        BleLog.add(tag, "断开 status=$status（本次连接 $alive，最后收帧在 ${rxAgo} 前） → ${reasonOf(status)}")
                        emit(State.Failed(reasonOf(status)))
                        scheduleReconnect()
                    } else {
                        emit(State.Idle)
                    }
                }
            } catch (e: Throwable) {
                Log.e(tag, "onConnectionStateChange failed", e)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            try {
                if (g !== gatt) return
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    emit(State.Failed("发现服务失败 status=$status"))
                    closeGatt()
                    scheduleReconnect()
                    return
                }
                pickCharacteristics(g)
                BleLog.add(tag, "服务发现完成：$channelInfo")
                BleLog.add(tag, g.services.orEmpty().joinToString(" | ") { svc ->
                    val sn = shortUuid(svc.uuid) ?: svc.uuid.toString().take(8)
                    sn + "[" + svc.characteristics.joinToString(",") { c ->
                        val cn = shortUuid(c.uuid) ?: c.uuid.toString().take(8)
                        val pr = StringBuilder()
                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) pr.append('W')
                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) pr.append('w')
                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) pr.append('N')
                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) pr.append('I')
                        if (c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) pr.append('R')
                        "$cn(${if (pr.isEmpty()) "-" else pr})"
                    } + "]"
                })
                // 没有可写特征 = 根本发不出轮询请求，这台设备连上也不会出数据：
                // 不能报 Connected（那会弹「已连接」而主界面其实一直 --）
                if (writeChar == null) {
                    BleLog.add(tag, "这台设备没有任何可写特征 → 连上也发不出请求")
                    emit(State.Failed("没有可写的特征，连上也发不出请求"))
                    closeGatt()
                    scheduleReconnect()
                    return
                }
                notifyChar?.let { enableNotify(g, it) }
                extraNotify.forEach { enableNotify(g, it) }
                val name = try { g.device.name } catch (e: SecurityException) { null } ?: g.device.address
                reconnectAttempts = 0
                everConnected = true
                emit(State.Connected(name))
            } catch (e: Throwable) {
                Log.e(tag, "onServicesDiscovered failed", e)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            lastRxAt = SystemClock.elapsedRealtime()
            BleLog.add(tag, "收 ${shortUuid(ch.uuid) ?: "?"} ${value.size}B: " + BleLog.hex(value))
            // 框架给的数组可能被复用，复制一份再交给解析层
            inbound.tryEmit(value.copyOf())
        }

        @Deprecated("Android 12 及以下走这个重载")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val v = try { ch.value } catch (e: Exception) { null } ?: return
            lastRxAt = SystemClock.elapsedRealtime()
            BleLog.add(tag, "收 ${shortUuid(ch.uuid) ?: "?"} ${v.size}B: " + BleLog.hex(v))
            inbound.tryEmit(v.copyOf())
        }
    }

    /**
     * 扫描期间暂停自动重连。
     *
     * 原因（现场事实）：打开 App 后这一路在 60 秒窗口里每 10 秒 connectGatt 一次，
     * 设备只要处在「连接态/正在连接」就不再发广播，扫描器还可能与连接抢控制器——
     * 主人遇到的就是「板子近在咫尺却搜不到」。所以扫描前先把连接让出来。
     */
    fun pauseForScan() {
        // 已经在出数据（3 秒内收到过帧）就别动它：扫描是为了找设备，不是把好的连接掐掉
        val fresh = SystemClock.elapsedRealtime() - lastRxAt < 3_000
        if (fresh) {
            Log.i(tag, "链路正在出数据，扫描不动它")
            return
        }
        autoPaused = true
        main.removeCallbacks(reconnectTask)
        if (gatt != null) closeGatt()
        Log.i(tag, "auto reconnect paused for scan")
    }

    /** 扫描结束/用户点连接时恢复：还想连着就立刻再连一次 */
    fun resumeAfterScan() {
        if (!autoPaused) return
        autoPaused = false
        Log.i(tag, "auto reconnect resumed")
        val d = lastDevice
        if (wantConnected && gatt == null && d != null) connectGattTo(d)
    }

    /** 断线后按 1.5s、3s、6s… 退避重连，最多 [MAX_RECONNECT] 次；连上即清零 */
    private fun scheduleReconnect() {
        if (!wantConnected || autoPaused) return
        lastDevice ?: return
        val inWindow = inAutoWindow()
        if (!inWindow) {
            if (retryUntil > 0) {
                // 窗口刚刚过期：不再自作主张重连（用户要求「60 秒之后不再自动连接」）
                retryUntil = 0L
                Log.i(tag, "auto reconnect window expired")
                return
            }
            if (reconnectAttempts >= MAX_RECONNECT) {
                if (everConnected) {
                    // 之前连上过、出过数据的链路：不放弃，降级为每 60 秒慢试一次，直到连回来或用户点「断开」
                    if (reconnectAttempts == MAX_RECONNECT) {
                        BleLog.add(tag, "快重连 $MAX_RECONNECT 次都没连上；这条链路之前是好的 → 改为每 ${SLOW_RETRY_MS / 1000} 秒再试")
                    }
                    reconnectAttempts = MAX_RECONNECT + 1
                    main.removeCallbacks(reconnectTask)
                    main.postDelayed(reconnectTask, SLOW_RETRY_MS)
                } else {
                    Log.i(tag, "auto reconnect gave up after $reconnectAttempts attempts")
                    BleLog.add(tag, "自动重连 $MAX_RECONNECT 次都没连上，已停手（要连需到连接页点「连接」）")
                }
                return
            }
        } else if (reconnectAttempts >= HARD_CAP) {
            // 窗口内的保险丝：退避到 6 秒也够失败几十次了，防呆
            Log.i(tag, "auto reconnect hit hard cap $HARD_CAP inside window")
            return
        }
        reconnectAttempts++
        // 窗口内退避压到 1.5s / 3s / 6s（60 秒里能试十几次）；窗口外 1.5s→3s→6s→12s→20s…（封顶 20s）
        val delayMs = if (inWindow) minOf(6_000L, 1_500L shl (reconnectAttempts - 1).coerceAtMost(2))
        else minOf(20_000L, 1_500L shl (reconnectAttempts - 1).coerceAtMost(4))
        main.removeCallbacks(reconnectTask)
        main.postDelayed(reconnectTask, delayMs)
    }

    private fun pickCharacteristics(g: BluetoothGatt) {
        val all = g.services.orEmpty()
        fun inScope(svcUuid: UUID): Boolean {
            if (serviceFilter.isEmpty()) return true
            val s = shortUuid(svcUuid) ?: return true
            return s in serviceFilter
        }
        // 过滤后要「非标准 SIG 服务（自定义服务）排在标准服务前面」：
        // 标准服务（1800 Generic Access、1801、180A Device Information…）不会承载厂家数据，
        // 真数据在厂家自定义服务里（FF00→FF01 通知 / FF02 写，就是嘉佰达这种）。
        // 之前 00010203-… 那类自定义 UUID 服务排在后面却先被跨服务兜底选中，写进了一个
        // 既没有 CCCD 也不回数据的特征 —— 这次按「自定义优先、同服务配对优先」排序，从根上避开它。
        fun isStdSig(u: UUID): Boolean {
            val x = shortUuid(u) ?: return false
            val v = try { x.toInt(16) } catch (e: Exception) { return false }
            return v in 0x1800..0x19FF
        }
        val scoped = all.filter { inScope(it.uuid) }.sortedBy { if (isStdSig(it.uuid)) 1 else 0 }.ifEmpty { all }

        fun canWrite(c: BluetoothGattCharacteristic) =
            c.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

        fun canNotify(c: BluetoothGattCharacteristic) =
            c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

        // 候选通道按「可信度」排序，取第一个：
        //  0 = 同一特征既写又收（FFE1 这种透传模组，最稳）
        //  1 = 同服务内的写/收配对，且收的特征带 CCCD 描述符
        //  2 = 同服务内的写/收配对，收的特征没 CCCD
        //  3 = 跨服务凑合（有写没通知，或有通知没写）
        data class Chan(
            val svc: String,
            val w: BluetoothGattCharacteristic?,
            val n: BluetoothGattCharacteristic?,
            val rank: Int
        )

        val chans = ArrayList<Chan>()
        for (svc in scoped) {
            val ws = svc.characteristics.filter { canWrite(it) }
            val ns = svc.characteristics.filter { canNotify(it) }
            val s = shortUuid(svc.uuid) ?: svc.uuid.toString().take(8)
            // 必须按「同一个特征对象」配对，不能按 UUID 比：极空 FFE0/FFE1 是一个服务里两个同 UUID 的特征
            // （0x03 只写、0x05 只通知），按 UUID 比会把通知挂到那个只写的特征上，CCCD 写不进去 → 永远收不到数据
            val same = ws.firstOrNull { w -> ns.any { it === w } }
            if (same != null) chans += Chan(s, same, same, 0)
            if (ws.isNotEmpty() && ns.isNotEmpty()) {
                val withCccd = ns.firstOrNull { it.getDescriptor(CCCD) != null }
                if (withCccd != null) chans += Chan(s, ws.first(), withCccd, 1)
                chans += Chan(s, ws.first(), ns.first(), 2)
            }
        }
        val allW = scoped.asSequence().flatMap { it.characteristics.asSequence() }.firstOrNull { canWrite(it) }
        val allN = scoped.asSequence().flatMap { it.characteristics.asSequence() }.firstOrNull { canNotify(it) }
        if (allW != null || allN != null) {
            val s = scoped.firstOrNull { svc -> svc.characteristics.any { it.uuid == (allW ?: allN)?.uuid } }
            chans += Chan(shortUuid(s?.uuid ?: UUID(0, 0)) ?: "?", allW, allN, 3)
        }

        val listed = chans.sortedBy { it.rank }.firstOrNull()

        // 首选服务（如凌博控制器的 FFF0 数据口）：写口必须落在它里面，不允许被别的服务（FFC0 AT 口）顶掉。
        // 通知口就在同服务里找（同一特征能收最好 / 带 CCCD 的 / 任意可通知的），实在没有才借别的服务的。
        val pref = preferredService?.let { p -> scoped.firstOrNull { shortUuid(it.uuid) == p } }
        val prefW = pref?.characteristics?.firstOrNull { canWrite(it) }
        val best = if (pref != null && prefW != null) {
            val prefNs = pref.characteristics.filter { canNotify(it) }
            val pn = prefNs.firstOrNull { it === prefW }
                ?: prefNs.firstOrNull { it.getDescriptor(CCCD) != null }
                ?: prefNs.firstOrNull()
            Chan(shortUuid(pref.uuid) ?: "?", prefW, pn ?: listed?.n, 0)
        } else listed
        writeChar = best?.w
        notifyChar = best?.n ?: best?.w
        if (notifyChar == null) notifyChar = writeChar

        extraNotify.clear()
        if (notifyChar != null) {
            scoped.asSequence().flatMap { it.characteristics.asSequence() }
                .filter { canNotify(it) && it.uuid != notifyChar?.uuid && !isStdSig(it.service.uuid) }
                .take(4)
                .forEach { extraNotify += it }
        }
        channelInfo = if (best == null) "没找到可用通道" else
            "服务 ${best.svc} · 写 ${best.w?.let { shortUuid(it.uuid) ?: it.uuid.toString().take(8) } ?: "无"}" +
                " / 收 ${best.n?.let { shortUuid(it.uuid) ?: it.uuid.toString().take(8) } ?: "无"}" +
                (if (extraNotify.isEmpty()) "" else "（另订阅 ${extraNotify.size} 个）")
        Log.i(tag, "write=${writeChar?.uuid} notify=${notifyChar?.uuid} extra=${extraNotify.size} ch=$channelInfo")
    }

    @SuppressLint("MissingPermission")
    private fun enableNotify(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
        try {
            g.setCharacteristicNotification(ch, true)
            val cccd = ch.getDescriptor(CCCD)
            if (cccd == null) {
                BleLog.add(tag, "订阅 ${shortUuid(ch.uuid) ?: ch.uuid}：没有 CCCD 描述符，通知可能收不到")
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            BleLog.add(tag, "已订阅 ${shortUuid(ch.uuid) ?: ch.uuid}（CCCD 已写）")
        } catch (e: SecurityException) {
            BleLog.add(tag, "开通知被拒（权限）")
            emit(State.Failed("开通知被拒（权限）"))
        }
    }

    /**
     * 写一帧；返回是否受理。
     *
     * 写类型必须按特征自己声明的属性选（1.0 真源 writeOne 同一条规矩）：
     *  - 支持 PROPERTY_WRITE（有应答写）就先用 WRITE_TYPE_DEFAULT；
     *  - 只支持 PROPERTY_WRITE_NO_RESPONSE 的透传模组才用 WRITE_TYPE_NO_RESPONSE。
     * 以前不管属性一律硬塞 NO_RESPONSE：遇到只声明「有应答写」的特征，系统直接判失败，
     * 轮询帧一帧都发不出去 → 蓝牙显示连上、主界面却一直是 --。
     * 有应答写被拒（返回非成功）时，若该特征同时也支持无应答写，再退一步用 NO_RESPONSE 重试。
     */
    @SuppressLint("MissingPermission")
    fun write(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val ch = writeChar ?: return false
        return try {
            val props = ch.properties
            val canDef = (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
            val canNo = (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            if (!canDef && !canNo) return false
            val order = if (canDef) intArrayOf(
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            ) else intArrayOf(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
            for (wt in order) {
                if (wt == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT && !canDef) continue
                if (wt == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE && !canNo) continue
                val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(ch, bytes, wt) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    ch.writeType = wt
                    @Suppress("DEPRECATION")
                    ch.value = bytes
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(ch)
                }
                if (ok) {
                    BleLog.add(tag, "写 ${shortUuid(ch.uuid) ?: "?"} wt=$wt ok: " + BleLog.hex(bytes, 48))
                    return true
                }
                BleLog.add(tag, "写 ${shortUuid(ch.uuid) ?: "?"} wt=$wt 被拒")
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    /** 只关当前这条 GATT（不动重连意愿），重连前/换设备时用 */
    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        try { gatt?.disconnect() } catch (_: Exception) {}
        try { gatt?.close() } catch (_: Exception) {}
        gatt = null
        writeChar = null
        notifyChar = null
        extraNotify.clear()
        mtuPending = false
        main.removeCallbacks(mtuFallback)
    }

    /** 彻底关闭：取消待执行的重连，不再自动连（用户点「解除 / 断开」或仓库 stop 时调）
     *  必须 emit(Idle)：closeGatt() 会先把 gatt 置空，迟到的 onConnectionStateChange 因 `g !== gatt`
     *  被丢掉；不补这一下，状态流会一直停在 Connected，界面（连接页 / 仪表胶囊）要等看门狗 1 秒才回落。 */
    @SuppressLint("MissingPermission")
    fun close() {
        wantConnected = false
        reconnectAttempts = 0
        everConnected = false
        main.removeCallbacks(reconnectTask)
        closeGatt()
        retryUntil = 0L
        emit(State.Idle)
    }

    /**
     * 看门狗用：GATT 还挂着但一直收不到帧（界面就是「蓝牙已连上，等待数据…」），把它重建一次。
     * 和断线重连不同：这时 onConnectionStateChange 没来过，连接在我们看来还「活着」。
     * 只重建 GATT，不动绑定地址；wantConnected 为 false（用户已点断开）时什么都不做。
     */
    fun kickReconnect(reason: String) {
        if (!wantConnected) return
        val d = lastDevice ?: return
        BleLog.add(tag, "看门狗：$reason → 重建连接")
        reconnectAttempts = 0
        connectGattTo(d)
    }

    /**
     * 进入自动连接窗口（打开 APP 60 秒 / 手动点连接 30 秒）：只设窗口状态。
     * 真正发起连接由上层 [com.yibiaotong.cluster.data.TelemetryRepository.openWindow] 做一次
     * （有绑定地址 → connectByAddress；没绑定 → scan）。
     * 这里原来还会 `if (gatt == null && d != null) connectGattTo(d)`，紧接着上层又 connectByAddress →
     * 同一毫秒连续 connectGatt 两次、第一条被 closeGatt 掉（2026-12-23 日志里两路各出现两次「MTU 协商结果」就是它）。
     */
    fun beginAutoConnect(windowMs: Long) {
        retryUntil = SystemClock.elapsedRealtime() + windowMs
        reconnectAttempts = 0
        wantConnected = true
    }

    /** 手上是否有 GATT 对象（连接中 / 已连 / 发现服务中）：有就别再发起新的 connectGatt 或扫描 */
    fun hasLink(): Boolean = gatt != null

    /**
     * 窗口结束收口：这路已经出数据（[keepIfConnected]）就保留 wantConnected，交给原来的断线重连；
     * 还没连上就彻底停手 —— 停止扫描/重连并把状态打回 Idle，界面老老实实显示「未连接」。
     */
    fun endAutoConnect(keepIfConnected: Boolean) {
        retryUntil = 0L
        if (keepIfConnected) return
        if (gatt != null) return          // 链路在，只是还没等到帧：别把它掐了
        wantConnected = false
        reconnectAttempts = 0
        main.removeCallbacks(reconnectTask)
        emit(State.Idle)
    }

    /** 是否处在自动连接窗口内（界面用来显示「正在自动搜索…」） */
    fun inAutoWindow(): Boolean = retryUntil > 0 && SystemClock.elapsedRealtime() < retryUntil

    fun isConnected(): Boolean = gatt != null && writeChar != null

    private fun emit(s: State) {
        state.tryEmit(s)
    }

    /**
     * 断链状态码中文化。只翻译 Android `BluetoothGatt` 里有明确定义的码，
     * 其余原样显示 status=N（不认识就说不认识，不编原因）：
     *  - 8   GATT_CONN_TIMEOUT（0x08）连接超时
     *  - 19  GATT_CONN_TERMINATE_PEER_USER（0x13）对端（设备）主动断开
     *  - 22  GATT_CONN_TERMINATE_LOCAL_HOST（0x16）本机侧主动断开
     *  - 133 GATT_ERROR（0x85）通用错误，常见于服务发现失败
     */
    private fun reasonOf(status: Int): String = when (status) {
        0 -> "连接已断开"
        // 只写 Android 状态码与 AOSP 定义，不再写「多为被别的 App 抢占 / 被别的手机占着连接」那种猜测：
        // 那是妲己以前自己加的推断，没有任何证据，主人看到只会去查并不存在的「其他设备占用」。
        8 -> "连接超时（Android status=8 GATT_CONN_TIMEOUT）：链路断了 20 秒内没等到对端回应"
        19 -> "对端断开（Android status=19 GATT_CONN_TERMINATE_PEER_USER）：设备那一侧结束了连接"
        22 -> "本机断开（Android status=22 GATT_CONN_TERMINATE_LOCAL_HOST）"
        133 -> "GATT 错误（Android status=133 GATT_ERROR）"
        else -> "连接断开 status=$status"
    }

    private fun shortUuid(u: UUID): String? {
        val s = u.toString().uppercase()
        return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805F9B34FB")) s.substring(4, 8) else null
    }

    companion object {
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** 掉线后自动重连次数（6 → 10：1.5s→20s 退避，约 2 分 20 秒；行驶中一次抖动后给它更多时间自己回来） */
        private const val MAX_RECONNECT = 10
        /** 快重连全部失败后的慢试间隔（只对「连上过、出过数据」的链路） */
        private const val SLOW_RETRY_MS = 60_000L
        /** 自动窗口内的保险丝（次数），防呆用；真正收口靠窗口时间 */
        private const val HARD_CAP = 40
    }
}
