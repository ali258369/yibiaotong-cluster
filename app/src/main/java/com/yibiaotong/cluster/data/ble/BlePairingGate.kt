package com.yibiaotong.cluster.data.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 系统配对弹窗拦截 / 自动应答（给安卓 11 及以下的车机平板用）。
 *
 * 现场（2026-12-24，安卓 9 平板，主人照片）：
 *  · 连凌博控制器 LBMC-xxxx 时系统自己弹出「要与 LBMC-xxxx 配对吗？」的 PIN 输入框，
 *    但控制器根本没有密码；点取消后 GATT 断开报 status=133 GATT_ERROR；
 *  · 同一控制器在安卓 14 手机上不弹窗、正常连 → 是低版本安卓蓝牙栈对「外设安全请求」直接走配对流程。
 *
 * 机制（已对 Android 9 源码核实）：外设发起安全请求时，BondStateMachine.sendDisplayPinIntent
 * 发**有序广播** android.bluetooth.device.action.PAIRING_REQUEST（带 EXTRA_PAIRING_VARIANT），
 * 系统 Settings 的 BluetoothPairingRequest（manifest 里没写 priority = 0）收到后弹对话框。
 * 所以：高优先级接收器先到 → 先应答 → abortBroadcast() 把后面的系统接收器挡掉，弹窗就不出。
 *
 * 接口可用性（已验证）：
 *  · BluetoothDevice.setPin(byte[]) 是**公开 API**（android.jar API 19 起就有，不是隐藏 API），
 *    只要求 BLUETOOTH_ADMIN —— 本 App 有（manifest 里 maxSdkVersion=30，安卓 9 上照常授予）。
 *    alpha99 用反射调它是绕远路，alpha100 改成直接调。
 *  · setPairingConfirmation(boolean) 也是公开 API，但要 BLUETOOTH_PRIVILEGED（签名权限）→ 普通 App 会被拒。
 *  · cancelPairingUserInput() 等同 cancelBondProcess（= 用户点取消）→ 不用。
 *
 * 两路同时挂：manifest 静态接收器（进程没起来也能收）+ 运行时动态接收器（priority MAX）。
 */
object BlePairingGate {

    private const val TAG = "配对"
    private const val PREF = "ble_pairing_gate"

    /** EXTRA_PAIRING_VARIANT 的取值是 @hide，SDK 里没有 → 按 AOSP 源码抄 */
    const val V_PIN = 0
    const val V_PIN_16 = 1
    const val V_PASSKEY = 2
    const val V_PASSKEY_CONFIRMATION = 3
    const val V_CONSENT = 4
    const val V_DISPLAY_PASSKEY = 5
    const val V_DISPLAY_PIN = 6
    const val V_OOB_CONSENT = 7

    /** 「没有密码」→ 依次试这些（系统对话框自己也提示 0000 / 1234 最常见） */
    private val PINS = listOf("0000", "1234", "000000", "123456", "888888")

    data class Status(
        val supported: Boolean = false,
        val dynamicOk: Boolean = false,
        val received: Int = 0,
        val pinSent: Int = 0,
        val pinRefused: Int = 0,
        val confirmed: Int = 0,
        val abortOk: Int = 0,
        val bondOk: Int = 0,
        val bondFail: Int = 0,
        val lastVariant: Int = -1,
        val lastPin: String = ""
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private var installed = false
    private var appContext: Context? = null

    fun bindContext(context: Context) { appContext = context.applicationContext }

    fun variantName(v: Int): String = when (v) {
        V_PIN -> " PIN"
        V_PIN_16 -> " PIN16"
        V_PASSKEY -> " PASSKEY"
        V_PASSKEY_CONFIRMATION -> " 数字确认"
        V_CONSENT -> " JustWorks"
        V_DISPLAY_PASSKEY -> " 显示密码"
        V_DISPLAY_PIN -> " 显示PIN"
        V_OOB_CONSENT -> " OOB确认"
        else -> ""
    }

    /** 一句话状态（连接页直接显示，截图就能看出拦截有没有在跑） */
    fun statusLine(s: Status = _status.value): String {
        if (!s.supported) return "配对拦截：安卓 ${Build.VERSION.RELEASE} 不需要（系统不弹这个框）"
        val reg = if (s.dynamicOk) "已就绪" else "未注册"
        if (s.received == 0) return "配对拦截：$reg · 还没收到过配对请求"
        return "配对拦截：$reg · 收到 ${s.received} 次（方式 ${s.lastVariant}${variantName(s.lastVariant)}）" +
            " · 拦下 ${s.abortOk} · 填PIN 成功/被拒 ${s.pinSent}/${s.pinRefused}" +
            (if (s.lastPin.isNotEmpty()) " · 上次PIN ${s.lastPin}" else "") +
            " · 配对成功/失败 ${s.bondOk}/${s.bondFail}"
    }

    private fun set(f: (Status) -> Status) { _status.value = f(_status.value) }

    /** App 启动时调一次（TelemetryRepository.start()） */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun install(context: Context) {
        if (installed) return
        bindContext(context)
        val supported = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        set { it.copy(supported = supported) }
        if (!supported) return
        installed = true
        val app = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            priority = Int.MAX_VALUE
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(dynReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(dynReceiver, filter)
            }
            set { it.copy(dynamicOk = true) }
            BleLog.addAlways(TAG, "配对拦截已就绪（安卓 ${Build.VERSION.RELEASE}）：静态 + 动态两路接收器")
        } catch (t: Throwable) {
            BleLog.addAlways(TAG, "动态接收器注册失败：${t.javaClass.simpleName} ${t.message}")
        }
    }

    private val dynReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) = handle(c, intent) { abortBroadcast() }
    }

    /** 静态接收器（AndroidManifest 注册）也走这里 */
    fun handle(context: Context, intent: Intent, abort: () -> Unit) {
        when (intent.action) {
            BluetoothDevice.ACTION_PAIRING_REQUEST -> onPairingRequest(intent, abort)
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> onBondChanged(context, intent)
        }
    }

    private fun dev(intent: Intent): BluetoothDevice? = try {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    } catch (t: Throwable) {
        null
    }

    private fun onPairingRequest(intent: Intent, abort: () -> Unit) {
        val d = dev(intent) ?: return
        val variant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
        val key = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, 0)
        val addr = runCatching { d.address }.getOrNull() ?: "?"
        val name = runCatching { d.name }.getOrNull() ?: "?"
        val bond = runCatching { d.bondState }.getOrNull() ?: -1
        set { it.copy(received = it.received + 1, lastVariant = variant) }
        BleLog.addAlways(
            TAG,
            "系统要弹配对框：$name ($addr) 方式=$variant${variantName(variant)} key=$key 当前bondState=$bond"
        )

        when (variant) {
            V_CONSENT, V_PASSKEY_CONFIRMATION, V_OOB_CONSENT -> {
                val ok = tryConfirm(d)
                if (ok) {
                    set { it.copy(confirmed = it.confirmed + 1) }
                    BleLog.addAlways(TAG, "已自动确认配对（方式=$variant）")
                    abortAndCount(abort)
                } else {
                    BleLog.addAlways(TAG, "自动确认被拒（要 BLUETOOTH_PRIVILEGED）→ 这次让系统弹确认框，点确认即可")
                }
            }
            V_PIN, V_PASSKEY -> {
                val pin = nextPin(addr)
                val ok = tryPin(d, pin)
                set {
                    it.copy(
                        pinSent = it.pinSent + if (ok) 1 else 0,
                        pinRefused = it.pinRefused + if (ok) 0 else 1,
                        lastPin = pin
                    )
                }
                BleLog.addAlways(
                    TAG,
                    if (ok) "已填 PIN=$pin（方式=$variant），等配对结果" else "填 PIN=$pin 被系统拒绝（方式=$variant）"
                )
                // 不论填没填成，都把系统弹窗拦掉：填成了会自己配完；没填成让 SMP 静默超时，
                // 至少不给主人一个「必须输密码、输了也不对」的框
                abortAndCount(abort)
            }
            V_PIN_16 -> {
                BleLog.addAlways(TAG, "16 位 PIN（少见）→ 只拦弹窗，不猜密码")
                abortAndCount(abort)
            }
            else -> BleLog.addAlways(TAG, "配对方式 $variant 不认识 → 不拦，交给系统")
        }
    }

    private fun abortAndCount(abort: () -> Unit) {
        val ok = try {
            abort(); true
        } catch (t: Throwable) {
            BleLog.addAlways(TAG, "abortBroadcast 抛异常：${t.javaClass.simpleName} ${t.message}")
            false
        }
        if (ok) {
            set { it.copy(abortOk = it.abortOk + 1) }
            BleLog.addAlways(TAG, "已调用 abortBroadcast 拦系统弹窗")
        }
    }

    private fun onBondChanged(context: Context, intent: Intent) {
        val d = dev(intent) ?: return
        val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
        val prev = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1)
        val addr = runCatching { d.address }.getOrNull() ?: "?"
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        when (state) {
            BluetoothDevice.BOND_BONDING -> BleLog.addAlways(TAG, "配对开始：$addr")
            BluetoothDevice.BOND_BONDED -> {
                set { it.copy(bondOk = it.bondOk + 1) }
                val pin = _status.value.lastPin
                BleLog.addAlways(TAG, "配对成功：$addr（用过的 PIN=$pin，以后优先用它）")
                if (pin.isNotEmpty()) sp.edit().putString("ok_$addr", pin).apply()
            }
            BluetoothDevice.BOND_NONE -> if (prev == BluetoothDevice.BOND_BONDING) {
                set { it.copy(bondFail = it.bondFail + 1) }
                BleLog.addAlways(TAG, "配对失败：$addr（PIN 不对或超时）→ 下次换下一个默认值")
                val i = sp.getInt("idx_$addr", 0)
                sp.edit().putInt("idx_$addr", (i + 1) % PINS.size).apply()
            }
        }
    }

    private fun nextPin(addr: String): String {
        val sp = appContext?.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val ok = sp?.getString("ok_$addr", null)
        if (ok != null) return ok
        val idx = (sp?.getInt("idx_$addr", 0) ?: 0).coerceIn(0, PINS.size - 1)
        return PINS[idx]
    }

    private fun tryPin(d: BluetoothDevice, pin: String): Boolean = try {
        d.setPin(pin.toByteArray(Charsets.US_ASCII))
    } catch (t: Throwable) {
        BleLog.addAlways(TAG, "setPin 异常：${t.javaClass.simpleName} ${t.message}")
        false
    }

    private fun tryConfirm(d: BluetoothDevice): Boolean = try {
        d.setPairingConfirmation(true)
    } catch (t: Throwable) {
        BleLog.addAlways(TAG, "setPairingConfirmation 异常：${t.javaClass.simpleName}")
        false
    }

    /** 当前系统版本是否需要这套拦截（连接页决定要不要显示状态行） */
    fun supported(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
}

/** manifest 静态接收器：进程没起来时也能先应答/拦一下 */
class PairingRequestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BlePairingGate.bindContext(context)
        BlePairingGate.handle(context, intent) { abortBroadcast() }
    }
}
