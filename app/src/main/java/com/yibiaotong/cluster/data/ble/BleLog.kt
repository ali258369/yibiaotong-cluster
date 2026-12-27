package com.yibiaotong.cluster.data.ble

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 蓝牙连接日志（内存环形缓冲 + 手动导出成 txt）。
 *
 * 只记真实发生的事，不做推断也不补数据：
 *  · 连接状态变化（含 Android 的 status 码原值）
 *  · 服务发现完成后实际选中的 GATT 服务 / 写特征 / 收帧特征（换个固件 UUID 就会变，所以要记）
 *  · 每一次写请求的结果、每一帧收到的原始字节（十六进制，截断到 96 字节防爆）
 *  · 协议识别与解析结果摘要
 *
 * 用途：连接出问题时主人把这文件导出来发我，就能照着现场判断是「UUID 不在列表」、
 * 「写特征没选对」还是「板子根本没回帧」——不再靠猜。
 */
object BleLog {

    /**
     * 两条独立的环形缓冲：
     *  · [events]  事件行（连接/断开/发现服务/订阅/被拒/开始扫描…）—— 缓冲区封顶 [MAX_EVENT_LINES]，
     *              **不会被逐包明细冲掉**；
     *  · [packets] 逐包明细（「收 …」「写 …」「扫到 …」）—— 封顶 [MAX_PACKET_LINES]。
     *
     * 原因（2026-12-23 真机教训）：原来只有一个 2000 行的缓冲，而 CTRL 4 行/秒 + BMS 2~3 行/秒 ≈ 10 行/秒，
     * 2000 行只够约 3 分 20 秒。主人行驶中遇到的那次「断开」发生在前、点「开始记录」在后，
     * 导出时整个缓冲已经被收包行填满，**断开那一行 `断开 status=N` 早被挤掉**，没法判断是 8 / 19 / 133 哪一种。
     */
    private const val MAX_PACKET_LINES = 2000
    private const val MAX_EVENT_LINES = 600
    private val packets = ArrayDeque<String>()
    private val events = ArrayDeque<String>()
    private val lock = Any()
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** 逐包行（收/写/扫到）不进事件区；其余都算事件（「写 … 被拒」也算事件，不能被收包行冲掉） */
    private fun isPacket(msg: String): Boolean =
        (msg.startsWith("收 ") || msg.startsWith("写 ") || msg.startsWith("扫到 ")) && !msg.contains("被拒")

    /**
     * 记录开关。**默认关闭**：主人要求「点了记录才记录」，不点就一直不写缓冲（蓝牙帧再多也不占内存）。
     * 关了只是不再追加，已有内容不清。
     */
    @Volatile
    var enabled: Boolean = false

    private val _version = MutableStateFlow(0L)

    /** 每次追加/清空都会 +1，界面拿它触发重组 */
    val version: StateFlow<Long> = _version

    fun add(tag: String, msg: String) {
        if (!enabled) return
        val line = "${clock.format(Date())} [$tag] $msg"
        synchronized(lock) {
            val q = if (isPacket(msg)) packets else events
            q.addLast(line)
            val cap = if (q === packets) MAX_PACKET_LINES else MAX_EVENT_LINES
            while (q.size > cap) q.removeFirst()
        }
        _version.value = _version.value + 1
    }

    /**
     * 无条件记录（配对弹窗拦截这类**低频、决定性**事件用）：
     * 主人必须手动点「开始记录」才会留下日志，而这些事件往往在开记录之前就发生了，
     * 一漏就白跑一趟车。只给配对拦截用，不当普通日志入口。
     */
    fun addAlways(tag: String, msg: String) {
        val line = "${clock.format(Date())} [$tag] $msg"
        synchronized(lock) {
            events.addLast(line)
            while (events.size > MAX_EVENT_LINES) events.removeFirst()
        }
        _version.value = _version.value + 1
        android.util.Log.i("CLUSTER", "[$tag] $msg")
    }

    /** 界面滚动区用：事件在前、逐包明细在后，取最后 [last] 行 */
    fun snapshot(last: Int = 200): List<String> = synchronized(lock) {
        val all = events.toList() + packets.toList()
        if (all.size <= last) all else all.takeLast(last)
    }

    fun count(): Int = synchronized(lock) { events.size + packets.size }
    fun eventCount(): Int = synchronized(lock) { events.size }
    fun packetCount(): Int = synchronized(lock) { packets.size }

    fun clear() {
        synchronized(lock) { events.clear(); packets.clear() }
        _version.value = _version.value + 1
    }

    /** 十六进制（每字节两位，超长截断） */
    fun hex(b: ByteArray, max: Int = 96): String {
        val n = minOf(b.size, max)
        val sb = StringBuilder(n * 3 + 12)
        for (i in 0 until n) {
            val v = b[i].toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16).uppercase(Locale.US))
            if (i != n - 1) sb.append(' ')
        }
        if (b.size > max) sb.append(" …(共 ${b.size} 字节)")
        return sb.toString()
    }

    /** 导出到 App 外部目录 logs/ 下，返回文件路径（不弹分享，界面自己调 [share]） */
    fun export(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "logs")
        if (!dir.exists()) dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val f = File(dir, "仪表-连接日志-$stamp.txt")
        val head = StringBuilder()
        head.appendLine("# 智能无线仪表 · 蓝牙连接日志")
        head.appendLine("# 导出时间：" + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
        head.appendLine("# 行数：" + count() + "（事件 " + eventCount() + " + 收包 " + packetCount() + "）")
        head.appendLine("# 说明：先列事件（连接/断开/发现服务/订阅/被拒…，不会被收包行冲掉），再列逐包明细（最近约 3 分钟）")
        head.appendLine()
        head.appendLine("# ================= 事件 =================")
        val (ev, pk) = synchronized(lock) { events.toList() to packets.toList() }
        head.appendLine(ev.joinToString("\n"))
        head.appendLine("# ================= 逐包明细 =================")
        head.appendLine(pk.joinToString("\n"))
        f.writeText(head.toString())
        return f
    }

    }
